"""Banco de pruebas para un motor de predicción de teclado en español.

Mide, con la barra de 3 sugerencias típica de un teclado móvil:
  1. Siguiente palabra: ¿aparece la palabra correcta antes de teclear nada?
  2. Completado: ¿aparece tras teclear 1 o 2 letras?
  3. Ahorro de pulsaciones: el usuario teclea letra a letra y toca la
     sugerencia en cuanto aparece (como en Gboard).
  4. Corrección: se introduce una errata realista (tecla vecina, tilde
     olvidada, letra de más/de menos, letras cambiadas) y se mira si el
     motor recupera la palabra correcta.

Uso: python3 src/evaluar.py [--n 3000] [--semilla 1]
"""
import argparse
import json
import random
import sys
import time
import unicodedata
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from modelo import ModeloNgramas  # noqa: E402

RAIZ = Path(__file__).resolve().parent.parent
K = 3

# ---------------- teclado QWERTY español ----------------
FILAS = ["qwertyuiop", "asdfghjklñ", "zxcvbnm"]
DESPLAZ = [0.0, 0.25, 0.75]
POS = {c: (x + DESPLAZ[f], f) for f, fila in enumerate(FILAS) for x, c in enumerate(fila)}
VECINOS = {
    a: [b for b in POS if b != a and (POS[a][0] - POS[b][0]) ** 2 + (POS[a][1] - POS[b][1]) ** 2 <= 1.6]
    for a in POS
}
SIN_TILDE = str.maketrans("áéíóúü", "aeiouu")


def quitar_tildes(w):
    return w.translate(SIN_TILDE)


def base(c):
    return quitar_tildes(c)


# ---------------- generador de erratas ----------------
def errata(w, rnd):
    tipos = ["vecina", "vecina", "omision", "insercion", "transposicion"]
    if quitar_tildes(w) != w:
        tipos += ["tilde", "tilde", "tilde"]
    tipo = rnd.choice(tipos)
    if tipo == "tilde":
        return quitar_tildes(w), tipo
    i = rnd.randrange(len(w))
    c = base(w[i])
    if tipo == "vecina" and c in VECINOS:
        return w[:i] + rnd.choice(VECINOS[c]) + w[i + 1:], tipo
    if tipo == "omision":
        return w[:i] + w[i + 1:], tipo
    if tipo == "insercion" and c in VECINOS:
        return w[:i] + rnd.choice(VECINOS[c] + [c]) + w[i:], tipo
    if tipo == "transposicion" and i < len(w) - 1 and w[i] != w[i + 1]:
        return w[:i] + w[i + 1] + w[i] + w[i + 2:], tipo
    return w[:i] + rnd.choice(VECINOS.get(c, ["e"])) + w[i + 1:], "vecina"


# ---------------- corrector (SymSpell + distancia ponderada) ----------------
def borrados(w, d):
    res, frontera = {w}, {w}
    for _ in range(d):
        nueva = {x[:i] + x[i + 1:] for x in frontera for i in range(len(x))}
        res |= nueva
        frontera = nueva
    return res


def coste_sust(a, b):
    if a == b:
        return 0.0
    if base(a) == base(b):
        return 0.2  # solo cambia la tilde
    if base(b) in VECINOS.get(base(a), ()):
        return 0.6  # tecla vecina
    return 1.0


def distancia(a, b):
    """Damerau-Levenshtein con costes de teclado."""
    la, lb = len(a), len(b)
    d = [[0.0] * (lb + 1) for _ in range(la + 1)]
    for i in range(la + 1):
        d[i][0] = float(i)
    for j in range(lb + 1):
        d[0][j] = float(j)
    for i in range(1, la + 1):
        for j in range(1, lb + 1):
            d[i][j] = min(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + coste_sust(a[i - 1], b[j - 1]))
            if i > 1 and j > 1 and a[i - 1] == b[j - 2] and a[i - 2] == b[j - 1]:
                d[i][j] = min(d[i][j], d[i - 2][j - 2] + 0.8)
    return d[la][lb]


class Corrector:
    def __init__(self, modelo, max_dist=2, peso=4.0):
        self.m = modelo
        self.peso = peso
        self.max_dist = max_dist
        self.indice = {}
        for w in modelo.vocab:
            for x in borrados(quitar_tildes(w), max_dist):
                self.indice.setdefault(x, []).append(w)

    def corregir(self, tecleado, contexto, k=K):
        import math
        cands = set()
        for x in borrados(quitar_tildes(tecleado), self.max_dist):
            cands.update(self.indice.get(x, ()))
        puntuados = []
        for w in cands:
            dist = distancia(tecleado, w)
            if dist <= self.max_dist:
                puntuados.append((math.log(self.m.prob(w, contexto)) - self.peso * dist, w))
        puntuados.sort(reverse=True)
        return [w for _, w in puntuados[:k]]


# ---------------- evaluación ----------------
def cargar(nombre):
    return [l.split() for l in (RAIZ / "datos" / nombre).read_text(encoding="utf-8").splitlines() if l.strip()]


def muestrear(frases, n, rnd):
    posiciones = [(fi, i) for fi, f in enumerate(frases) for i in range(len(f))]
    return rnd.sample(posiciones, min(n, len(posiciones)))


def evaluar(modelo, frases, posiciones, rnd):
    r = {"siguiente_top1": 0, "siguiente_top3": 0, "prefijo1_top3": 0, "prefijo2_top3": 0,
         "pulsaciones_necesarias": 0, "pulsaciones_sin_ayuda": 0, "n": 0, "fuera_vocab": 0}
    for fi, i in posiciones:
        f = frases[fi]
        w, ctx = f[i], f[:i]
        r["n"] += 1
        if w not in modelo.vocab:
            r["fuera_vocab"] += 1
        sug = modelo.sugerir(ctx, "", K)
        r["siguiente_top1"] += bool(sug) and sug[0] == w
        r["siguiente_top3"] += w in sug
        r["prefijo1_top3"] += w in modelo.sugerir(ctx, w[:1], K)
        r["prefijo2_top3"] += len(w) >= 2 and w in modelo.sugerir(ctx, w[:2], K)
        # ahorro de pulsaciones: letras tecleadas + 1 toque (o + espacio)
        sin_ayuda = len(w) + 1
        necesarias = sin_ayuda
        for j in range(len(w)):
            if w in (sug if j == 0 else modelo.sugerir(ctx, w[:j], K)):
                necesarias = j + 1
                break
        r["pulsaciones_necesarias"] += necesarias
        r["pulsaciones_sin_ayuda"] += sin_ayuda
    n = r["n"]
    return {
        "siguiente palabra (acierta la 1ª)": r["siguiente_top1"] / n,
        "siguiente palabra (en las 3)": r["siguiente_top3"] / n,
        "tras 1 letra (en las 3)": r["prefijo1_top3"] / n,
        "tras 2 letras (en las 3)": r["prefijo2_top3"] / n,
        "ahorro de pulsaciones": 1 - r["pulsaciones_necesarias"] / r["pulsaciones_sin_ayuda"],
        "palabras fuera de vocabulario": r["fuera_vocab"] / n,
    }


def evaluar_correccion(modelo, frases, posiciones, rnd):
    corr = Corrector(modelo)
    ok1 = ok3 = n = 0
    por_tipo = {}
    for fi, i in posiciones:
        f = frases[fi]
        w = f[i]
        if len(w) < 3 or w not in modelo.vocab:
            continue
        mal, tipo = errata(w, rnd)
        if mal == w or mal in modelo.vocab:
            continue  # la errata forma otra palabra válida: caso distinto
        sug = corr.corregir(mal, f[:i])
        n += 1
        ok1 += bool(sug) and sug[0] == w
        ok3 += w in sug
        t = por_tipo.setdefault(tipo, [0, 0])
        t[0] += bool(sug) and sug[0] == w
        t[1] += 1
    res = {"corrección (acierta la 1ª)": ok1 / n, "corrección (en las 3)": ok3 / n}
    for tipo, (a, tot) in sorted(por_tipo.items()):
        res[f"  · errata '{tipo}' (1ª)"] = a / tot
    return res


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--n", type=int, default=3000, help="palabras de prueba")
    ap.add_argument("--semilla", type=int, default=1)
    ap.add_argument("--ngramas", choices=["todos", "4", "ninguno"], default="todos",
                    help="qué modelos de n-gramas evaluar ('4' = solo el 4-grama, como referencia)")
    ap.add_argument("--transformador", action="append", default=[],
                    help="ruta a un modelo de src/transformador.py (se puede repetir)")
    ap.add_argument("--salida", default="resultados", help="nombre de los ficheros .json y .md")
    args = ap.parse_args()

    test = cargar("test.txt")
    sistemas = [
        ("Solo frecuencia · 14 M palabras", "train_subs_es.txt", 1),
        ("Trigramas · ACTIV-ES (0,9 M)", "train_activ.txt", 3),
        ("Bigramas · 14 M palabras", "train_subs_es.txt", 2),
        ("Trigramas · 14 M palabras", "train_subs_es.txt", 3),
        ("4-gramas · 14 M palabras", "train_subs_es.txt", 4),
    ]
    if args.ngramas == "4":
        sistemas = [x for x in sistemas if x[0].startswith("4-gramas")]
    elif args.ngramas == "ninguno":
        sistemas = []
    sistemas += [(f"Transformador · {Path(r).stem.replace('transformador_', '')}", r, None) for r in args.transformador]

    resultados = {}
    for nombre, fichero, orden in sistemas:
        t0 = time.time()
        if orden is None:
            from transformador import ModeloTransformador
            m = ModeloTransformador(fichero)
        else:
            m = ModeloNgramas(orden=orden).entrenar(cargar(fichero))
        rnd = random.Random(args.semilla)
        pos = muestrear(test, args.n, rnd)
        res = evaluar(m, test, pos, rnd)
        res.update(evaluar_correccion(m, test, pos, random.Random(args.semilla + 1)))
        res["tamaño del vocabulario"] = len(m.vocab)
        resultados[nombre] = res
        print(f"{nombre}: {time.time() - t0:.0f}s", file=sys.stderr)

    (RAIZ / f"{args.salida}.json").write_text(json.dumps(resultados, ensure_ascii=False, indent=2), encoding="utf-8")
    lineas = []
    nombres = list(resultados)
    filas = list(resultados[nombres[0]])
    lineas.append("| Métrica | " + " | ".join(nombres) + " |")
    lineas.append("|---" * (len(nombres) + 1) + "|")
    for fila in filas:
        vals = []
        for nm in nombres:
            v = resultados[nm][fila]
            vals.append(f"{v}" if "vocabulario" in fila and "tamaño" in fila else f"{100 * v:.1f} %")
        lineas.append(f"| {fila} | " + " | ".join(vals) + " |")
    (RAIZ / f"{args.salida}.md").write_text("\n".join(lineas) + "\n", encoding="utf-8")
    print("\n".join(lineas))


if __name__ == "__main__":
    main()
