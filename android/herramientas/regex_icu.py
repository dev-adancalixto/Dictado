#!/usr/bin/env python3
"""Compila con ICU (el motor de expresiones regulares de Android) todas las expresiones de la app.

Uso: python3 regex_icu.py <patrones-exportados.txt> <carpeta de código Kotlin>

- El archivo lo genera PatronesRegexTest (expresiones guardadas en objetos, incluidas las construidas).
- Además se buscan en el código los literales Regex("...") sin interpolación.
Sale con error si alguna no compila: en el teléfono haría fallar la app.
"""
import pathlib
import sys

import icu

ESCAPES = {"\\": "\\", '"': '"', "n": "\n", "t": "\t", "$": "$", "r": "\r", "'": "'"}


def literales(codigo: str):
    i = 0
    while True:
        i = codigo.find('Regex("', i)
        if i < 0:
            return
        j = i + len('Regex("')
        texto, interpolado = [], False
        while j < len(codigo) and codigo[j] != '"':
            c = codigo[j]
            if c == "\\":
                texto.append(ESCAPES.get(codigo[j + 1], "\\" + codigo[j + 1]))
                j += 2
                continue
            if c == "$" and j + 1 < len(codigo) and (codigo[j + 1].isalpha() or codigo[j + 1] == "{"):
                interpolado = True
            texto.append(c)
            j += 1
        if not interpolado:
            yield "".join(texto)
        i = j


def main():
    exportados, carpeta = sys.argv[1], sys.argv[2]
    patrones = [p.replace("\\n", "\n") for p in pathlib.Path(exportados).read_text(encoding="utf-8").splitlines() if p]
    for kt in pathlib.Path(carpeta).rglob("*.kt"):
        patrones += list(literales(kt.read_text(encoding="utf-8")))
    errores = 0
    for p in sorted(set(patrones)):
        try:
            icu.RegexPattern.compile(p)
        except icu.ICUError as e:
            errores += 1
            print(f"NO COMPILA EN ANDROID: {p!r}\n  {e}")
    print(f"{len(set(patrones))} expresiones revisadas con ICU {icu.ICU_VERSION}; {errores} con error.")
    sys.exit(1 if errores else 0)


if __name__ == "__main__":
    main()
