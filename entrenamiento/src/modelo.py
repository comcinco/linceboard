"""Modelo de n-gramas con suavizado Kneser-Ney interpolado.

orden=1 equivale a "solo frecuencia" (un diccionario clásico sin contexto).
"""
import math
from collections import Counter, defaultdict

INICIO = "<s>"


class ModeloNgramas:
    def __init__(self, orden=3, descuento=0.75, min_frec=2):
        self.orden = orden
        self.D = descuento
        self.min_frec = min_frec

    # ---------- entrenamiento ----------
    def entrenar(self, frases):
        frases = list(frases)
        frec = Counter(w for f in frases for w in f)
        self.vocab = {w for w, c in frec.items() if c >= self.min_frec}
        self.frec = {w: frec[w] for w in self.vocab}

        # conteos[n][contexto][palabra], contexto = tupla de n-1 palabras
        self.conteos = [None] + [defaultdict(Counter) for _ in range(self.orden)]
        for f in frases:
            toks = [INICIO] * (self.orden - 1) + [w if w in self.vocab else "<unk>" for w in f]
            for i in range(self.orden - 1, len(toks)):
                w = toks[i]
                if w == "<unk>":
                    continue
                for n in range(1, self.orden + 1):
                    ctx = tuple(toks[i - n + 1:i])
                    if "<unk>" in ctx:
                        break
                    self.conteos[n][ctx][w] += 1

        # Kneser-Ney: en órdenes inferiores se usan "continuaciones"
        # (en cuántos contextos distintos aparece cada n-grama).
        self.cont = [None] + [defaultdict(Counter) for _ in range(self.orden)]
        for n in range(2, self.orden + 1):
            for ctx, palabras in self.conteos[n].items():
                for w in palabras:
                    self.cont[n - 1][ctx[1:]][w] += 1
        self.tabla = {}
        for n in range(1, self.orden + 1):
            fuente = self.conteos[n] if n == self.orden else self.cont[n]
            for ctx, palabras in fuente.items():
                total = sum(palabras.values())
                self.tabla[(n, ctx)] = (palabras, total, len(palabras))

        # unigramas ordenados y por prefijo, para completar palabras
        uni = self.tabla.get((1, ()))[0] if self.orden > 1 else self.conteos[1][()]
        self.uni_orden = sorted(self.vocab, key=lambda w: -uni.get(w, 0))
        self.por_prefijo = defaultdict(list)
        for w in self.uni_orden:
            for k in range(1, min(len(w), 6) + 1):
                self.por_prefijo[w[:k]].append(w)
        return self

    # ---------- probabilidad ----------
    def prob(self, w, contexto):
        ctx = tuple(contexto[-(self.orden - 1):]) if self.orden > 1 else ()
        ctx = (INICIO,) * (self.orden - 1 - len(ctx)) + ctx
        return self._p(w, ctx, len(ctx) + 1)

    def _p(self, w, ctx, n):
        if n == 0:
            return 1.0 / (len(self.vocab) + 1)
        entrada = self.tabla.get((n, ctx))
        if entrada is None:
            return self._p(w, ctx[1:], n - 1)
        palabras, total, tipos = entrada
        c = palabras.get(w, 0)
        lam = self.D * tipos / total
        return max(c - self.D, 0) / total + lam * self._p(w, ctx[1:], n - 1)

    # ---------- sugerencias ----------
    def candidatos(self, contexto, prefijo="", max_uni=30):
        """Palabras candidatas: las vistas tras el contexto + las más frecuentes."""
        cands = set()
        ctx = tuple(contexto[-(self.orden - 1):]) if self.orden > 1 else ()
        ctx = (INICIO,) * (self.orden - 1 - len(ctx)) + ctx
        for n in range(self.orden, 1, -1):
            e = self.tabla.get((n, ctx[len(ctx) - n + 1:]))
            if e:
                cands.update(w for w in e[0] if w.startswith(prefijo))
        base = self.por_prefijo.get(prefijo[:6], []) if prefijo else self.uni_orden
        for w in base:
            if w.startswith(prefijo):
                cands.add(w)
                max_uni -= 1
                if max_uni <= 0:
                    break
        return cands

    def sugerir(self, contexto, prefijo="", k=3):
        cands = self.candidatos(contexto, prefijo)
        return sorted(cands, key=lambda w: -self.prob(w, contexto))[:k]

    def perplejidad(self, frases):
        lp, n = 0.0, 0
        for f in frases:
            for i, w in enumerate(f):
                if w in self.vocab:
                    lp += math.log(self.prob(w, f[:i]))
                    n += 1
        return math.exp(-lp / n)
