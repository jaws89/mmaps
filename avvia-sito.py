# MMaps – avvia il sito sul Mac.
# Uso: python3 avvia-sito.py   poi apri http://localhost:8765
# Dice al browser di non tenere copie vecchie dei file,
# così vedi sempre l'ultima versione dopo ogni modifica.

import functools
import http.server
import pathlib

CARTELLA = pathlib.Path(__file__).resolve().parent / "sito"
PORTA = 8765


class SenzaCopieVecchie(http.server.SimpleHTTPRequestHandler):
    def end_headers(self):
        self.send_header("Cache-Control", "no-store")
        super().end_headers()


gestore = functools.partial(SenzaCopieVecchie, directory=str(CARTELLA))
print(f"MMaps è acceso: apri http://localhost:{PORTA}  (per spegnere: Ctrl+C)")
http.server.ThreadingHTTPServer(("127.0.0.1", PORTA), gestore).serve_forever()
