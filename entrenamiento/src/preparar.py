"""Prepara los corpus: una frase por línea, en minúsculas, solo palabras.

Fuentes (en datos/crudo):
  - activ-es/       Subtítulos de 183 películas españolas (ACTIV-ES, GPL-2).
  - opensubtitles/  OpenSubtitles v2024, variante es_ES (español de España), de OPUS.

Salida en datos/:
  test.txt            Subtítulos de 18 películas españolas de ACTIV-ES que no se usan para entrenar.
  train_activ.txt     Las demás películas de ACTIV-ES.
  train_subs_es.txt   ACTIV-ES + OpenSubtitles es_ES.

La separación es por título (código IMDb): ningún título de la prueba
aparece en el entrenamiento. Además se quitan del entrenamiento las frases
largas idénticas a alguna de la prueba, por si un título estuviera con otro código.
"""
import html
import random
import re
import sys
from pathlib import Path

RAIZ = Path(__file__).resolve().parent.parent
CRUDO = RAIZ / "datos" / "crudo"
PALABRA = re.compile(r"[a-záéíóúüñ]+(?:'[a-záéíóúüñ]+)?")
ACOTACION = re.compile(r"\([^)]*\)|\[[^\]]*\]")  # ( RUIDOS ), ( Llora ), [música]
N_PELIS_TEST = 18


def tokenizar(frase):
    return PALABRA.findall(frase.lower())


def frases_subtitulos(ruta):
    texto = ACOTACION.sub(" ", ruta.read_text(encoding="utf-8", errors="ignore"))
    texto = texto.replace(" ...", " ... ").replace("...", " . ")
    for trozo in re.split(r"(?<=[.!?])\s+", texto):
        toks = tokenizar(trozo)
        if len(toks) >= 2:
            yield toks


ETIQUETA = re.compile(r"<[^>]+>")
BLOQUE_S = re.compile(r"<s\b[^>]*>(.*?)</s>", re.S)


def frases_opensubtitles(ruta):
    """Un subtítulo de OPUS en XML: cada <s> es ya una frase."""
    for bloque in BLOQUE_S.findall(ruta.read_text(encoding="utf-8", errors="ignore")):
        texto = html.unescape(ETIQUETA.sub(" ", bloque))
        texto = ETIQUETA.sub(" ", texto)  # etiquetas <i> escapadas
        toks = tokenizar(ACOTACION.sub(" ", texto))
        if len(toks) >= 2:
            yield toks


def imdb(ruta):
    """Código IMDb de un fichero de ACTIV-ES (último campo del nombre)."""
    return ruta.stem.rsplit("_", 1)[1].lstrip("0")


def titulos_opensubtitles(excluir):
    """Un fichero por título (el más largo), sin los títulos excluidos."""
    por_titulo = {}
    for f in (CRUDO / "opensubtitles" / "OpenSubtitles" / "raw" / "es_ES").glob("*/*/*.xml"):
        codigos = {x.lstrip("0") for x in f.parent.name.split("_")}
        if codigos & excluir:
            continue
        actual = por_titulo.get(f.parent.name)
        if actual is None or f.stat().st_size > actual.stat().st_size:
            por_titulo[f.parent.name] = f
    return [por_titulo[k] for k in sorted(por_titulo)]


def escribir(nombre, docs, quitar=frozenset()):
    n_frases = n_pal = 0
    with open(RAIZ / "datos" / f"{nombre}.txt", "w", encoding="utf-8") as f:
        for lector, ruta in docs:
            for toks in lector(ruta):
                if len(toks) >= 6 and tuple(toks) in quitar:
                    continue
                f.write(" ".join(toks) + "\n")
                n_frases += 1
                n_pal += len(toks)
    print(f"{nombre}: {n_frases} frases, {n_pal} palabras", file=sys.stderr)


def main():
    subs = CRUDO / "activ-es"
    espana = sorted(subs.glob("es_Spain_*.run"))
    rnd = random.Random(42)
    test_pelis = set(rnd.sample(espana, N_PELIS_TEST))
    es_train = [(frases_subtitulos, p) for p in espana if p not in test_pelis]
    es_test = [(frases_subtitulos, p) for p in sorted(test_pelis)]

    excluir = {imdb(p) for p in test_pelis}
    os_train = [(frases_opensubtitles, p) for p in titulos_opensubtitles(excluir)]
    print(f"OpenSubtitles: {len(os_train)} títulos", file=sys.stderr)

    escribir("test", es_test)
    frases_test = {tuple(l.split()) for l in (RAIZ / "datos" / "test.txt").read_text().splitlines()}
    escribir("train_activ", es_train, frases_test)
    escribir("train_subs_es", es_train + os_train, frases_test)
    (RAIZ / "datos" / "pelis_test.txt").write_text("\n".join(p.name for p in sorted(test_pelis)) + "\n")


if __name__ == "__main__":
    main()
