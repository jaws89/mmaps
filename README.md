# MMaps

Meno svolte. Una strada più facile da ricordare.

Un navigatore per bici che sceglie il percorso più facile da memorizzare:
poche svolte, riferimenti visibili (statue, negozi, semafori) e una voce che legge il percorso.

## Provarlo sul Mac

```bash
python3 avvia-sito.py
```

Poi apri http://localhost:8765

## Dati e servizi

- Mappe e riferimenti: © [OpenStreetMap](https://www.openstreetmap.org/copyright), tramite OpenFreeMap, Overpass e Nominatim.
- Calcolo dei percorsi: [BRouter](https://brouter.de).

## Voci del navigatore

Voci [Piper](https://github.com/rhasspy/piper), scelte da [piperhub.org](https://piperhub.org/voices/language/it/), che girano nel browser:

- **Paola** e **Serena**: voci ufficiali di Piper ([rhasspy/piper-voices](https://huggingface.co/rhasspy/piper-voices), MIT). Registrazioni di Paola: CC0. Registrazioni di Serena: [committa/serena-synthetic-it-27h](https://huggingface.co/datasets/committa/serena-synthetic-it-27h), CC-BY-4.0.
- **Aurora**: [kirys79/piper_italiano](https://huggingface.co/kirys79/piper_italiano), CC-BY-4.0.
- **Ugo**: [Einrich99/PiperTTS-UGO-Italian](https://huggingface.co/Einrich99/PiperTTS-UGO-Italian), CC-BY-4.0.

Programmi usati: [onnxruntime-web](https://github.com/microsoft/onnxruntime) (MIT) e [piper-wasm](https://www.npmjs.com/package/@diffusionstudio/piper-wasm) (MIT).
