// MMaps – calcolo del percorso con BRouter.
// Il profilo "memorizzabile" (profilo-mmaps.brf) viene caricato una volta
// sul server pubblico di BRouter. Poi a ogni calcolo mandiamo solo
// il costo delle svolte e l'interruttore dei parchi.

const Percorso = (() => {
  const SERVER = "https://brouter.de/brouter";
  let idProfilo = null;

  async function caricaProfilo() {
    const testo = await fetch("profilo-mmaps.brf").then((r) => {
      if (!r.ok) throw new Error("profilo-mancante");
      return r.text();
    });
    const risposta = await fetch(SERVER + "/profile", {
      method: "POST",
      headers: { "Content-Type": "text/plain" },
      body: testo,
    });
    const dati = await risposta.json();
    if (!dati.profileid) throw new Error("profilo-rifiutato");
    idProfilo = dati.profileid;
  }

  // Cursore da 0 (Poche) a 100 (Tante) → costo di una svolta, in metri.
  // 0 → 2000 m, 50 → 200 m, 100 → 20 m. Scala "a moltiplicazione",
  // così ogni tratto del cursore cambia il comportamento in modo simile.
  function costoSvolta(cursore) {
    return Math.round(2000 * Math.pow(20 / 2000, cursore / 100));
  }

  async function chiedi(partenza, arrivo, opzioni) {
    const url = new URL(SERVER);
    url.searchParams.set("lonlats", `${partenza[0]},${partenza[1]}|${arrivo[0]},${arrivo[1]}`);
    url.searchParams.set("profile", idProfilo);
    url.searchParams.set("alternativeidx", "0");
    url.searchParams.set("format", "geojson");
    url.searchParams.set("timode", "2");
    url.searchParams.set("profile:turncost_mmaps", String(costoSvolta(opzioni.cursore)));
    // BRouter vuole 1 e 0 (con "true" e "false" risponde con un errore).
    url.searchParams.set("profile:passa_parchi", opzioni.parchi ? "1" : "0");
    url.searchParams.set("profile:preferisci_ciclabili", opzioni.ciclabili && !opzioni.aPiedi ? "1" : "0");
    url.searchParams.set("profile:a_piedi", opzioni.aPiedi ? "1" : "0");
    const risposta = await fetch(url);
    const testo = await risposta.text();
    if (!risposta.ok) throw new Error(testo || "percorso");
    return JSON.parse(testo);
  }

  // Restituisce { coordinate, lunghezza (m), indicazioni (grezze di BRouter) }
  async function calcola(partenza, arrivo, opzioni) {
    if (!idProfilo) await caricaProfilo();
    let dati;
    try {
      dati = await chiedi(partenza, arrivo, opzioni);
    } catch (e) {
      // Il server cancella i profili dopo un po': lo ricarichiamo e riproviamo una volta.
      if (/profile/i.test(e.message)) {
        await caricaProfilo();
        dati = await chiedi(partenza, arrivo, opzioni);
      } else {
        throw e;
      }
    }
    const f = dati.features[0];
    return {
      coordinate: f.geometry.coordinates.map((c) => [c[0], c[1]]),
      lunghezza: Number(f.properties["track-length"]),
      indicazioni: f.properties.voicehints || [],
    };
  }

  return { calcola };
})();
