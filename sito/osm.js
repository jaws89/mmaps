// MMaps – una sola domanda a OpenStreetMap (Overpass) per ogni percorso.
// Chiede insieme, lungo tutta la linea del percorso:
//   - le vie con un nome (per nomi.js);
//   - i riferimenti visibili (per riferimenti.js, che tiene quelli vicino alle svolte).

const Osm = (() => {
  // Server Overpass: li proviamo insieme e usiamo il primo che risponde.
  const SERVER = [
    "https://overpass-api.de/api/interpreter",
    "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
    "https://overpass.private.coffee/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
  ];
  const ATTESA_MAX = 60000; // millisecondi

  const ll = (p) => `${p[1].toFixed(6)},${p[0].toFixed(6)}`;

  // La linea del percorso, con un punto circa ogni 40 metri (domanda più leggera).
  function lineaSemplice(coord) {
    const punti = [coord[0]];
    let fatti = 0;
    for (let i = 1; i < coord.length; i++) {
      const a = coord[i - 1], b = coord[i];
      fatti += Math.hypot((b[0] - a[0]) * 78000, (b[1] - a[1]) * 111000);
      if (fatti > 40) { punti.push(b); fatti = 0; }
    }
    punti.push(coord[coord.length - 1]);
    return punti.map(ll).join(",");
  }

  // coordinate: la linea del percorso.
  // Restituisce { vie: [...], riferimenti: [...] } lungo tutto il percorso.
  async function chiedi(coordinate) {
    const linea = lineaSemplice(coordinate);
    const cerca = [
      `nwr(around:50,${linea})[shop~"^(supermarket|car|convenience|department_store|mall)$"];`,
      `nwr(around:50,${linea})[shop][name];`,
      `nwr(around:50,${linea})[amenity~"^(fuel|fast_food|pharmacy|bank|hospital|place_of_worship|cinema|theatre|school|university|post_office|townhall|library|police|fire_station|marketplace|fountain)$"];`,
      `nwr(around:50,${linea})[amenity~"^(cafe|bar|restaurant|ice_cream|pub)$"][name];`,
      `nwr(around:50,${linea})[historic~"^(memorial|monument|statue|castle|tower)$"];`,
      `nwr(around:50,${linea})[tourism=artwork];`,
      `nwr(around:50,${linea})[railway~"^(subway_entrance|station|level_crossing|tram_stop)$"];`,
      `node(around:30,${linea})[highway=bus_stop];`,
      `node(around:20,${linea})[highway=traffic_signals];`,
      `nwr(around:40,${linea})[place=square];`,
    ].join("");
    const domanda =
      `[out:json][timeout:30];` +
      `way(around:25,${linea})[highway][name]->.vie;.vie out tags geom;` +
      `(${cerca})->.rif;.rif out tags center;`;

    const tentativi = () => SERVER.map(async (url) => {
      const risposta = await fetch(url, {
        method: "POST",
        body: new URLSearchParams({ data: domanda }),
        signal: AbortSignal.timeout(ATTESA_MAX),
      });
      if (!risposta.ok) throw new Error("overpass " + risposta.status);
      const dati = await risposta.json();
      if (!Array.isArray(dati.elements)) throw new Error("overpass vuoto");
      return dati.elements;
    });
    // I server a volte sono pieni: riproviamo fino a 4 volte, aspettando sempre un po' di più.
    let elementi = null;
    for (const attesa of [0, 10000, 20000, 40000]) {
      if (attesa) await new Promise((ok) => setTimeout(ok, attesa));
      try { elementi = await Promise.any(tentativi()); break; } catch (e) { /* riproviamo */ }
    }
    if (!elementi) throw new Error("overpass non risponde");

    // Le vie hanno la forma ("geometry"); i riferimenti hanno un punto solo.
    const risultato = { vie: [], riferimenti: [] };
    for (const e of elementi) {
      if (e.geometry) {
        risultato.vie.push(e);
      } else {
        const lat = e.lat ?? e.center?.lat;
        const lon = e.lon ?? e.center?.lon;
        if (lat != null) risultato.riferimenti.push({ punto: [lon, lat], tags: e.tags || {}, id: e.type + e.id });
      }
    }
    return risultato;
  }

  return { chiedi };
})();
