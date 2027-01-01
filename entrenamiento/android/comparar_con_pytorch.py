"""Compara la inferencia en Kotlin (ModeloNeuronal.kt, .tecl int8) con PyTorch.

Uso (desde la raíz del proyecto):
  .venv/bin/python android/comparar_con_pytorch.py preparar   # escribe contextos
  java -jar prueba.jar modelos/transformador_base.tecl modelos/transformador_base_vocab.txt \
       <contextos> <salida_kotlin>
  .venv/bin/python android/comparar_con_pytorch.py comparar <salida_kotlin>
"""
import math
import random
import sys
from pathlib import Path

RAIZ = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(RAIZ / "src"))
CONTEXTOS = RAIZ / "android" / "contextos_prueba.txt"
N, MAX_PREV = 1000, 3  # HeliBoard da como mucho 3 palabras anteriores


def preparar():
    frases = [l.split() for l in (RAIZ / "datos" / "test.txt").read_text(encoding="utf-8").splitlines() if l.strip()]
    rnd = random.Random(7)
    pos = rnd.sample([(f, i) for f in range(len(frases)) for i in range(len(frases[f]))], N)
    CONTEXTOS.write_text("\n".join(" ".join(frases[f][max(0, i - MAX_PREV):i]) for f, i in pos) + "\n", encoding="utf-8")
    print(f"{N} contextos en {CONTEXTOS}")


def comparar(salida_kotlin):
    import torch
    from transformador import ModeloTransformador
    m = ModeloTransformador(RAIZ / "modelos" / "transformador_base_fp16.pt")
    ctxs = CONTEXTOS.read_text(encoding="utf-8").split("\n")[:N]
    kot = Path(salida_kotlin).read_text(encoding="utf-8").splitlines()
    top1 = top3 = 0
    difs = []
    for c, linea in zip(ctxs, kot):
        k = [(x.rsplit(":", 1)[0], float(x.rsplit(":", 1)[1])) for x in linea.split("\t")]
        d = m.distribucion(c.split())
        d[:2] = 0
        orden = d.argsort()[::-1][:5]
        ref = [(m.lista[i], math.log(d[i])) for i in orden]
        top1 += k[0][0] == ref[0][0]
        top3 += {w for w, _ in k[:3]} == {w for w, _ in ref[:3]}
        # diferencia de log-prob en las palabras de referencia
        for w, lp in ref[:3]:
            lk = dict(k).get(w)
            if lk is not None:
                difs.append(abs(lk - (lp + math.log(1 - 0))))
    difs.sort()
    print(f"misma 1ª sugerencia: {top1 / len(kot):.1%} · mismas 3 sugerencias: {top3 / len(kot):.1%}")
    print(f"|Δ log-prob| en las 3 primeras: mediana {difs[len(difs) // 2]:.4f} · p95 {difs[len(difs) * 95 // 100]:.4f}")


if __name__ == "__main__":
    preparar() if sys.argv[1] == "preparar" else comparar(sys.argv[2])
