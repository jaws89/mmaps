// MMaps – la mappa: disegno, segni di partenza e arrivo, ricerca indirizzi.

const Mappa = (() => {
  const MILANO = [9.19, 45.464];
  const notte = window.matchMedia("(prefers-color-scheme: dark)").matches;
  const STILE = notte
    ? "https://tiles.openfreemap.org/styles/dark"
    : "https://tiles.openfreemap.org/styles/positron";

  const mappa = new maplibregl.Map({
    container: "mappa",
    style: STILE,
    center: MILANO,
    zoom: 13,
    attributionControl: { compact: false },
  });
  mappa.addControl(new maplibregl.NavigationControl({ showCompass: false }), "top-right");

  const pronta = new Promise((ok) => mappa.on("load", ok));

  // --- Segni di partenza e arrivo ---
  function creaSegno(tipo, lettera) {
    const el = document.createElement("div");
    el.className = "segno " + tipo;
    el.textContent = lettera;
    el.setAttribute("aria-label", tipo === "partenza" ? "Partenza" : "Arrivo");
    return new maplibregl.Marker({ element: el, draggable: true });
  }
  const segni = {
    partenza: creaSegno("partenza", "P"),
    arrivo: creaSegno("arrivo", "A"),
  };

  function metti(tipo, lngLat) {
    segni[tipo].setLngLat(lngLat).addTo(mappa);
  }
  function togli(tipo) {
    segni[tipo].remove();
  }
  function quandoSposti(tipo, fn) {
    segni[tipo].on("dragend", () => fn(segni[tipo].getLngLat()));
  }

  // --- Segni delle svolte ---
  let segniSvolte = [];
  function mettiSvolte(svolte, alClic) {
    segniSvolte.forEach((s) => s.remove());
    segniSvolte = [];
    svolte.forEach((sv, i) => {
      if (sv.leggera) return; // le curve leggere non hanno un segno
      const el = document.createElement("div");
      el.className = "segno svolta";
      el.textContent = String(sv.numero);
      el.addEventListener("click", (e) => { e.stopPropagation(); alClic(i); });
      segniSvolte.push(new maplibregl.Marker({ element: el }).setLngLat(sv.punto).addTo(mappa));
    });
  }

  // --- Etichette dei riferimenti (Eni, Esselunga, statue…) e semafori ---
  let segniRiferimenti = [];
  function togliRiferimenti() {
    segniRiferimenti.forEach((s) => s.remove());
    segniRiferimenti = [];
  }
  function mettiRiferimenti(scelte) {
    togliRiferimenti();
    scelte.forEach((sc) => {
      // Le note personali sono già sulla mappa (note.js): niente doppioni.
      if (sc.riferimento && !sc.riferimento.personale) {
        const el = document.createElement("div");
        el.className = "etichetta";
        el.textContent = sc.riferimento.etichetta;
        segniRiferimenti.push(
          new maplibregl.Marker({ element: el, anchor: "bottom", offset: [0, -6] })
            .setLngLat(sc.riferimento.punto).addTo(mappa)
        );
      }
      if (sc.semaforo) {
        const el = document.createElement("div");
        el.className = "semaforo";
        el.setAttribute("aria-label", "Semaforo");
        el.innerHTML = `<svg viewBox="0 0 12 24" aria-hidden="true">
          <rect x="0.5" y="0.5" width="11" height="23" rx="3" fill="#111418" stroke="#FFFFFF"/>
          <circle cx="6" cy="6" r="2.6" fill="#FF3B30"/>
          <circle cx="6" cy="12" r="2.6" fill="#FFCC00"/>
          <circle cx="6" cy="18" r="2.6" fill="#34C759"/></svg>`;
        segniRiferimenti.push(
          new maplibregl.Marker({ element: el }).setLngLat(sc.semaforo.punto).addTo(mappa)
        );
      }
    });
  }

  // --- Linea del percorso ---
  async function disegnaPercorso(coordinate) {
    await pronta;
    const dati = { type: "Feature", geometry: { type: "LineString", coordinates: coordinate } };
    const fonte = mappa.getSource("percorso");
    if (fonte) {
      fonte.setData(dati);
    } else {
      mappa.addSource("percorso", { type: "geojson", data: dati });
      mappa.addLayer({
        id: "percorso-bordo",
        type: "line",
        source: "percorso",
        layout: { "line-join": "round", "line-cap": "round" },
        paint: { "line-color": notte ? "#FFFFFF" : "#111418", "line-width": 10, "line-opacity": 0.6 },
      });
      mappa.addLayer({
        id: "percorso-linea",
        type: "line",
        source: "percorso",
        layout: { "line-join": "round", "line-cap": "round" },
        paint: { "line-color": "#FF5A1F", "line-width": 6 },
      });
    }
  }

  async function cancellaPercorso() {
    await pronta;
    const fonte = mappa.getSource("percorso");
    if (fonte) fonte.setData({ type: "FeatureCollection", features: [] });
    segniSvolte.forEach((s) => s.remove());
    segniSvolte = [];
    togliRiferimenti();
  }

  function inquadra(coordinate) {
    const box = coordinate.reduce(
      (b, c) => b.extend(c),
      new maplibregl.LngLatBounds(coordinate[0], coordinate[0])
    );
    mappa.fitBounds(box, { padding: 60, duration: 600 });
  }

  function vaiA(punto) {
    mappa.flyTo({ center: punto, zoom: 17, duration: 700 });
  }

  // --- Ricerca indirizzi (Nominatim di OpenStreetMap) ---
  // Regola d'uso di Nominatim: al massimo una richiesta al secondo.
  let ultimaRichiesta = 0;
  async function aspettaTurno() {
    const attesa = ultimaRichiesta + 1100 - Date.now();
    if (attesa > 0) await new Promise((r) => setTimeout(r, attesa));
    ultimaRichiesta = Date.now();
  }

  async function cercaIndirizzo(testo) {
    await aspettaTurno();
    const url = new URL("https://nominatim.openstreetmap.org/search");
    url.searchParams.set("q", testo);
    url.searchParams.set("format", "jsonv2");
    url.searchParams.set("limit", "1");
    url.searchParams.set("addressdetails", "1");
    url.searchParams.set("countrycodes", "it");
    url.searchParams.set("accept-language", "it");
    // Preferisce i risultati intorno a Milano, senza escludere il resto.
    url.searchParams.set("viewbox", "8.95,45.62,9.45,45.33");
    const risposta = await fetch(url);
    if (!risposta.ok) throw new Error("ricerca");
    const risultati = await risposta.json();
    if (!risultati.length) return null;
    const r = risultati[0];
    return { punto: [Number(r.lon), Number(r.lat)], nome: nomeBreve(r, true) };
  }

  async function nomeDelPunto(punto) {
    try {
      await aspettaTurno();
      const url = new URL("https://nominatim.openstreetmap.org/reverse");
      url.searchParams.set("lon", punto[0]);
      url.searchParams.set("lat", punto[1]);
      url.searchParams.set("format", "jsonv2");
      url.searchParams.set("zoom", "18");
      url.searchParams.set("accept-language", "it");
      const risposta = await fetch(url);
      if (!risposta.ok) return null;
      return nomeBreve(await risposta.json());
    } catch {
      return null;
    }
  }

  // conNome = true: se il luogo ha un nome (per esempio "Stazione Centrale") usa quello.
  // Dopo un clic sulla mappa invece usiamo la via, più utile di un nome di ufficio.
  function nomeBreve(r, conNome = false) {
    const a = r.address || {};
    if (conNome && r.name) return r.name;
    const via = a.road || a.pedestrian || a.cycleway || a.footway || a.square;
    if (via) return a.house_number ? `${via} ${a.house_number}` : via;
    return (r.display_name || "").split(",").slice(0, 2).join(",");
  }

  return {
    mappa, metti, togli, quandoSposti, mettiSvolte, mettiRiferimenti,
    disegnaPercorso, cancellaPercorso, inquadra, vaiA,
    cercaIndirizzo, nomeDelPunto, aspettaTurno,
  };
})();
