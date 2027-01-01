"""Transformador pequeño a nivel de palabra para predicción de teclado.

Predice la distribución de la siguiente palabra dado el contexto. La misma
distribución sirve para las tres tareas del banco de pruebas:
  - siguiente palabra: las k más probables;
  - completado: las k más probables que empiezan por lo tecleado;
  - corrección: P(palabra | contexto) se combina con el modelo de erratas.

Las palabras fuera del vocabulario del transformador reciben la probabilidad
de <unk> repartida según su frecuencia, así que el vocabulario del banco es
el mismo que el de los n-gramas (palabras vistas al menos 2 veces).

Entrenar:
  python src/transformador.py entrenar --config mini --minutos 20   # CPU, prueba
  python src/transformador.py entrenar --config base --epocas 3     # GPU
  python src/transformador.py exportar modelos/transformador_base.pt  # ONNX int8
  python src/transformador.py exportar-movil modelos/transformador_base_fp16.pt  # .tecl (Kotlin)
"""
import argparse
import json
import math
import sys
import time
from collections import Counter
from pathlib import Path

import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F

RAIZ = Path(__file__).resolve().parent.parent
UNK, INI = "<unk>", "<s>"

CONFIGS = {
    # ~3 M parámetros: para comprobar en CPU que todo funciona.
    "mini": dict(vocab=20000, d=128, capas=2, cabezas=4, ctx=32),
    # ~25 M parámetros (unos 25 MB en int8): el tamaño propuesto para el móvil.
    "base": dict(vocab=32000, d=384, capas=6, cabezas=6, ctx=48),
}


# ---------------- modelo ----------------
class Bloque(nn.Module):
    def __init__(self, d, cabezas, dropout):
        super().__init__()
        self.ln1, self.ln2 = nn.LayerNorm(d), nn.LayerNorm(d)
        self.qkv = nn.Linear(d, 3 * d)
        self.proy = nn.Linear(d, d)
        self.mlp = nn.Sequential(nn.Linear(d, 4 * d), nn.GELU(), nn.Linear(4 * d, d))
        self.cabezas = cabezas
        self.drop = nn.Dropout(dropout)

    def forward(self, x):
        B, T, D = x.shape
        q, k, v = self.qkv(self.ln1(x)).view(B, T, 3, self.cabezas, D // self.cabezas).unbind(2)
        a = F.scaled_dot_product_attention(q.transpose(1, 2), k.transpose(1, 2), v.transpose(1, 2), is_causal=True)
        x = x + self.drop(self.proy(a.transpose(1, 2).reshape(B, T, D)))
        return x + self.drop(self.mlp(self.ln2(x)))


class Transformador(nn.Module):
    def __init__(self, vocab, d, capas, cabezas, ctx, dropout=0.1):
        super().__init__()
        self.emb = nn.Embedding(vocab, d)
        self.pos = nn.Embedding(ctx, d)
        self.bloques = nn.ModuleList(Bloque(d, cabezas, dropout) for _ in range(capas))
        self.ln = nn.LayerNorm(d)
        self.ctx = ctx
        self.apply(self._init)

    @staticmethod
    def _init(m):
        if isinstance(m, (nn.Linear, nn.Embedding)):
            nn.init.normal_(m.weight, std=0.02)
        if isinstance(m, nn.Linear) and m.bias is not None:
            nn.init.zeros_(m.bias)

    def forward(self, ids):
        x = self.emb(ids) + self.pos(torch.arange(ids.shape[1], device=ids.device))
        for b in self.bloques:
            x = b(x)
        return self.ln(x) @ self.emb.weight.T  # salida atada a los embeddings


# ---------------- datos ----------------
def leer_corpus(ruta):
    with open(ruta, encoding="utf-8") as f:
        return [l.split() for l in f if l.strip()]


def construir_vocab(frases, n):
    frec = Counter(w for f in frases for w in f)
    palabras = [w for w, _ in frec.most_common(n - 2)]
    uni = {w: c for w, c in frec.items() if c >= 2}  # vocabulario del banco
    return [UNK, INI] + palabras, uni


def a_ids(frases, idx):
    ids = []
    for f in frases:
        ids.append(1)
        ids.extend(idx.get(w, 0) for w in f)
    return np.array(ids, dtype=np.int32)


# ---------------- entrenamiento ----------------
def entrenar(args):
    torch.manual_seed(0)
    cfg = dict(CONFIGS[args.config])
    disp = "cuda" if torch.cuda.is_available() else "cpu"
    frases = leer_corpus(RAIZ / "datos" / args.datos)
    vocab, uni = construir_vocab(frases, cfg["vocab"])
    idx = {w: i for i, w in enumerate(vocab)}
    datos = a_ids(frases, idx)
    cobertura = 1 - (datos == 0).mean()
    n_val = max(len(datos) // 100, cfg["ctx"] * 64)
    train, val = torch.from_numpy(datos[:-n_val]).long(), torch.from_numpy(datos[-n_val:]).long()
    print(f"{len(datos):,} tokens · vocabulario {len(vocab):,} · cobertura {100 * cobertura:.1f} % · {disp}", file=sys.stderr)

    modelo = Transformador(len(vocab), cfg["d"], cfg["capas"], cfg["cabezas"], cfg["ctx"]).to(disp)
    n_param = sum(p.numel() for p in modelo.parameters())
    print(f"{n_param / 1e6:.1f} M parámetros", file=sys.stderr)

    # bf16 solo en GPU que lo soportan de verdad (RTX 30xx/40xx, A100, H100...).
    usar_bf16 = disp == "cuda" and torch.cuda.is_bf16_supported(including_emulation=False)
    if disp == "cuda":
        print(f"GPU: {torch.cuda.get_device_name()} · bf16: {usar_bf16}", file=sys.stderr)
    T, B = cfg["ctx"], args.lote
    pasos_epoca = len(train) // (B * T)
    pasos = int(args.epocas * pasos_epoca) if args.epocas else 10**9
    opt = torch.optim.AdamW(modelo.parameters(), lr=args.lr, betas=(0.9, 0.95), weight_decay=0.1)
    calentamiento = 200
    t0 = time.time()
    limite = args.minutos * 60 if args.minutos else float("inf")

    def lr_en(paso, total):
        if paso < calentamiento:
            return args.lr * paso / calentamiento
        return args.lr * 0.5 * (1 + math.cos(math.pi * min(1.0, paso / total)))

    def evaluar_val():
        modelo.eval()
        with torch.no_grad():
            n = (len(val) - 1) // T
            xs = val[: n * T].view(n, T)
            ys = val[1: n * T + 1].view(n, T)
            perdidas = [F.cross_entropy(modelo(xs[i:i + 64].to(disp)).flatten(0, 1), ys[i:i + 64].flatten().to(disp)).item()
                        for i in range(0, n, 64)]
        modelo.train()
        return sum(perdidas) / len(perdidas)

    paso = 0
    modelo.train()
    while paso < pasos and time.time() - t0 < limite:
        # Con límite de tiempo, el calendario de LR se ajusta a los pasos estimados.
        total = pasos if args.epocas else max(paso + 1, int(paso * limite / max(time.time() - t0, 1e-9)))
        for g in opt.param_groups:
            g["lr"] = lr_en(paso, total)
        ini = torch.randint(0, len(train) - T - 1, (B,))
        x = torch.stack([train[i:i + T] for i in ini]).to(disp)
        y = torch.stack([train[i + 1:i + T + 1] for i in ini]).to(disp)
        with torch.autocast(disp, dtype=torch.bfloat16, enabled=usar_bf16):
            perdida = F.cross_entropy(modelo(x).flatten(0, 1).float(), y.flatten())
        opt.zero_grad(set_to_none=True)
        perdida.backward()
        torch.nn.utils.clip_grad_norm_(modelo.parameters(), 1.0)
        opt.step()
        paso += 1
        if paso % args.cada == 0:
            seg = time.time() - t0
            print(f"paso {paso} · pérdida {perdida.item():.3f} · {paso * B * T / seg:,.0f} tokens/s · "
                  f"{paso * B * T / len(train):.2f} épocas · {seg / 60:.1f} min", file=sys.stderr, flush=True)

    pv = evaluar_val()
    print(f"FIN: {paso} pasos · pérdida de validación {pv:.3f} (perplejidad {math.exp(pv):.0f}) · "
          f"{(time.time() - t0) / 60:.1f} min", file=sys.stderr)
    salida = RAIZ / "modelos" / f"transformador_{args.config}.pt"
    salida.parent.mkdir(exist_ok=True)
    torch.save({"config": cfg, "vocab": vocab, "uni": uni, "pesos": modelo.state_dict(),
                "info": {"pasos": paso, "val": pv, "param": n_param, "datos": args.datos}}, salida)
    print(f"Guardado en {salida}", file=sys.stderr)


# ---------------- uso en el banco de pruebas ----------------
class ModeloTransformador:
    """Misma interfaz que ModeloNgramas: vocab, prob(), sugerir()."""

    def __init__(self, ruta):
        torch.set_num_threads(max(1, torch.get_num_threads()))
        ck = torch.load(ruta, map_location="cpu", weights_only=False)
        c = ck["config"]
        self.red = Transformador(len(ck["vocab"]), c["d"], c["capas"], c["cabezas"], c["ctx"])
        self.red.load_state_dict(ck["pesos"])
        self.red.eval()
        self.ctx = c["ctx"]
        self.lista = ck["vocab"]
        self.idx = {w: i for i, w in enumerate(self.lista)}
        self.uni = ck["uni"]
        self.vocab = set(self.uni)
        # Palabras del banco que el transformador no tiene: comparten P(<unk>).
        fuera = {w: c for w, c in self.uni.items() if w not in self.idx}
        total = sum(fuera.values()) or 1
        self.p_fuera = {w: c / total for w, c in fuera.items()}
        self.fuera_por_prefijo = {}
        for w in sorted(fuera, key=lambda w: -fuera[w]):
            for k in range(1, min(len(w), 6) + 1):
                self.fuera_por_prefijo.setdefault(w[:k], []).append(w)
        # Índices del vocabulario del transformador por prefijo (hasta 6 letras).
        pref = {}
        for i, w in enumerate(self.lista[2:], start=2):
            for k in range(1, min(len(w), 6) + 1):
                pref.setdefault(w[:k], []).append(i)
        self.por_prefijo = {p: np.array(v) for p, v in pref.items()}
        self._cache = {}

    def distribucion(self, contexto):
        clave = tuple(contexto[-(self.ctx - 1):])
        d = self._cache.get(clave)
        if d is None:
            ids = [1] + [self.idx.get(w, 0) for w in clave]
            with torch.no_grad():
                logits = self.red(torch.tensor([ids]))[0, -1]
            d = torch.softmax(logits.float(), -1).numpy()
            if len(self._cache) > 20000:
                self._cache.clear()
            self._cache[clave] = d
        return d

    def prob(self, w, contexto):
        d = self.distribucion(contexto)
        i = self.idx.get(w)
        if i is not None and i > 1:
            return float(d[i]) + 1e-9
        return float(d[0]) * self.p_fuera.get(w, 0.0) + 1e-9

    def sugerir(self, contexto, prefijo="", k=3):
        d = self.distribucion(contexto)
        if prefijo:
            cand = self.por_prefijo.get(prefijo[:6], np.array([], dtype=int))
            if len(prefijo) > 6:
                cand = np.array([i for i in cand if self.lista[i].startswith(prefijo)], dtype=int)
        else:
            cand = np.arange(2, len(self.lista))
        mejores = []
        if len(cand):
            top = cand[np.argsort(-d[cand])[:k]]
            mejores = [(float(d[i]), self.lista[i]) for i in top]
        # Palabras raras fuera del vocabulario del transformador.
        for w in [w for w in self.fuera_por_prefijo.get(prefijo[:6], []) if w.startswith(prefijo)][:k] if prefijo else []:
            mejores.append((float(d[0]) * self.p_fuera[w], w))
        mejores.sort(reverse=True)
        return [w for _, w in mejores[:k]]


def exportar(args):
    """Exporta a ONNX (para ONNX Runtime en Android) y cuantiza a int8 si se puede."""
    ck = torch.load(args.modelo, map_location="cpu", weights_only=False)
    c = ck["config"]
    red = Transformador(len(ck["vocab"]), c["d"], c["capas"], c["cabezas"], c["ctx"])
    red.load_state_dict(ck["pesos"])
    red.eval()
    base = Path(args.modelo).with_suffix("")
    onnx = base.with_suffix(".onnx")
    torch.onnx.export(red, (torch.ones(1, 8, dtype=torch.long),), onnx, input_names=["ids"],
                      output_names=["logits"], dynamic_axes={"ids": {1: "n"}, "logits": {1: "n"}},
                      dynamo=False)
    (base.parent / (base.name + "_vocab.txt")).write_text("\n".join(ck["vocab"]) + "\n", encoding="utf-8")
    print(f"{onnx}: {onnx.stat().st_size / 1e6:.1f} MB", file=sys.stderr)
    try:
        from onnxruntime.quantization import QuantType, quantize_dynamic
        q = base.parent / (base.name + "_int8.onnx")
        quantize_dynamic(str(onnx), str(q), weight_type=QuantType.QInt8)
        print(f"{q}: {q.stat().st_size / 1e6:.1f} MB", file=sys.stderr)
    except ImportError:
        print("Para cuantizar a int8: pip install onnx onnxruntime", file=sys.stderr)


def exportar_movil(args):
    """Formato propio para la inferencia en Kotlin (HeliBoard), little-endian.

    Cabecera: b"TECL", versión, vocab, d, capas, cabezas, ctx (int32).
    Matrices de pesos (embeddings, qkv, proy, mlp): int8 con una escala float32
    por fila (primero las escalas, luego los int8). El resto, float32.
    Orden: emb, pos, por capa [ln1.w, ln1.b, qkv.W, qkv.b, proy.W, proy.b,
    ln2.w, ln2.b, mlp0.W, mlp0.b, mlp2.W, mlp2.b], ln.w, ln.b.
    """
    import struct
    ck = torch.load(args.modelo, map_location="cpu", weights_only=False)
    c, w = ck["config"], {k: v.float() for k, v in ck["pesos"].items()}
    salida = Path(args.modelo).with_suffix("").parent / (Path(args.modelo).stem.replace("_fp16", "") + ".tecl")
    with open(salida, "wb") as f:
        f.write(b"TECL" + struct.pack("<6i", 1, len(ck["vocab"]), c["d"], c["capas"], c["cabezas"], c["ctx"]))

        def f32(t):
            f.write(t.contiguous().numpy().astype("<f4").tobytes())

        def i8(t):
            escala = t.abs().amax(dim=1).clamp(min=1e-12) / 127.0
            q = torch.round(t / escala[:, None]).clamp(-127, 127).to(torch.int8)
            f32(escala)
            f.write(q.contiguous().numpy().tobytes())

        i8(w["emb.weight"])
        f32(w["pos.weight"])
        for i in range(c["capas"]):
            b = f"bloques.{i}."
            f32(w[b + "ln1.weight"]); f32(w[b + "ln1.bias"])
            i8(w[b + "qkv.weight"]); f32(w[b + "qkv.bias"])
            i8(w[b + "proy.weight"]); f32(w[b + "proy.bias"])
            f32(w[b + "ln2.weight"]); f32(w[b + "ln2.bias"])
            i8(w[b + "mlp.0.weight"]); f32(w[b + "mlp.0.bias"])
            i8(w[b + "mlp.2.weight"]); f32(w[b + "mlp.2.bias"])
        f32(w["ln.weight"]); f32(w["ln.bias"])
    voc = salida.with_name(salida.stem + "_vocab.txt")
    voc.write_text("\n".join(ck["vocab"]) + "\n", encoding="utf-8")
    print(f"{salida}: {salida.stat().st_size / 1e6:.1f} MB · {voc}", file=sys.stderr)


def main():
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="orden", required=True)
    x = sub.add_parser("exportar")
    x.add_argument("modelo")
    xm = sub.add_parser("exportar-movil", help="formato .tecl para la inferencia en Kotlin")
    xm.add_argument("modelo")
    e = sub.add_parser("entrenar")
    e.add_argument("--config", choices=CONFIGS, default="mini")
    e.add_argument("--datos", default="train_subs_es.txt")
    e.add_argument("--epocas", type=float, default=0, help="0 = usar --minutos")
    e.add_argument("--minutos", type=float, default=20)
    e.add_argument("--lote", type=int, default=64)
    e.add_argument("--lr", type=float, default=2e-3)
    e.add_argument("--cada", type=int, default=100)
    args = ap.parse_args()
    if args.orden == "exportar":
        exportar(args)
    elif args.orden == "exportar-movil":
        exportar_movil(args)
    elif args.orden == "entrenar":
        if args.epocas:
            args.minutos = 0
        entrenar(args)


if __name__ == "__main__":
    main()
