# MMaps – prepara una voce Piper per l'app Android (sherpa-onnx).
#
# Uso: python prepara_voce.py <url del file .onnx su Hugging Face> <cartella di uscita>
# Serve: pip install onnx onnxruntime
#
# Cosa fa (come gli script ufficiali di sherpa-onnx):
#   1. scarica il modello .onnx e il suo .onnx.json;
#   2. scrive dentro il modello le informazioni che sherpa-onnx cerca (lingua, frequenza…);
#   3. crea tokens.txt (l'elenco dei suoni con il loro numero);
#   4. crea anche una versione "int8", più leggera e veloce sul telefono.
# L'espeak-ng-data (le regole di pronuncia) si copia a parte: è la stessa per tutte le voci.

import json
import pathlib
import sys
import urllib.request

import onnx
from onnxruntime.quantization import QuantType, quantize_dynamic


def main(url, uscita):
    uscita = pathlib.Path(uscita)
    uscita.mkdir(parents=True, exist_ok=True)
    nome = url.rsplit("/", 1)[1]
    originale = uscita / ("originale-" + nome)
    if not originale.exists():
        urllib.request.urlretrieve(url, originale)
    config = json.loads(urllib.request.urlopen(url + ".json").read())

    # tokens.txt: "suono numero", una riga per suono
    with open(uscita / "tokens.txt", "w", encoding="utf-8") as f:
        for suono, numeri in config["phoneme_id_map"].items():
            # sherpa-onnx vuole un solo carattere per suono: saltiamo i "doppi" come "aɪ",
            # che in italiano non si usano quasi mai.
            if len(suono) == 1:
                f.write(f"{suono} {numeri[0]}\n")

    modello = onnx.load(str(originale))
    info = {
        "model_type": "vits",
        "comment": "piper",
        "language": "Italian",
        "voice": config["espeak"]["voice"],
        "has_espeak": "1",
        "n_speakers": str(config["num_speakers"]),
        "sample_rate": str(config["audio"]["sample_rate"]),
    }
    del modello.metadata_props[:]
    for chiave, valore in info.items():
        modello.metadata_props.add(key=chiave, value=valore)
    pieno = uscita / nome
    onnx.save(modello, str(pieno))

    leggero = uscita / nome.replace(".onnx", "-int8.onnx")
    quantize_dynamic(str(pieno), str(leggero), weight_type=QuantType.QUInt8)
    originale.unlink()
    print("Pronto:", pieno.name, leggero.name, "tokens.txt")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
