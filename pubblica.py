# MMaps – pubblica il sito su GitHub Pages.
# Uso: python3 pubblica.py "cosa è cambiato"
#
# 1. Mette un numero di versione nuovo sui file del sito (stile.css, *.js) in sito/index.html,
#    così il browser prende subito i file nuovi invece di quelli vecchi in memoria.
# 2. Salva le modifiche (commit), le carica su GitHub e aggiorna il ramo gh-pages.

import pathlib
import re
import subprocess
import sys
import time

CARTELLA = pathlib.Path(__file__).resolve().parent
PAGINA = CARTELLA / "sito" / "index.html"


def metti_versione():
    versione = time.strftime("%Y%m%d%H%M%S")
    testo = PAGINA.read_text(encoding="utf-8")
    # Solo i file nostri (non quelli che arrivano da internet, che iniziano con http).
    nuovo = re.sub(
        r'((?:src|href)="(?!https?:)[^"?]+\.(?:js|css))(?:\?v=\d+)?"',
        rf'\1?v={versione}"',
        testo,
    )
    PAGINA.write_text(nuovo, encoding="utf-8")
    return versione


def esegui(*comando):
    subprocess.run(comando, cwd=CARTELLA, check=True)


if __name__ == "__main__":
    messaggio = sys.argv[1] if len(sys.argv) > 1 else "Aggiornamento del sito"
    versione = metti_versione()
    esegui("git", "add", "-A")
    esegui("git", "commit", "-q", "-m", messaggio, "-m",
           "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>")
    esegui("git", "push", "-q")
    esegui("git", "subtree", "push", "--prefix", "sito", "origin", "gh-pages")
    print(f"Pubblicato. Versione {versione}. Tra un minuto è online.")
