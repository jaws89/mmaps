// MMaps – i nomi delle vie in cui si entra a ogni svolta.
//
// Come funziona:
//   1. Per ogni svolta prendiamo un punto circa 25 m DOPO la svolta,
//      cioè già dentro la via nuova.
//   2. Le vie con un nome vicino a quei punti arrivano da osm.js (Overpass).
//   3. Scegliamo la via più vicina che va nella stessa direzione del percorso.
// Se Overpass non risponde, chiediamo il nome a Nominatim, un punto alla volta.

const Nomi = (() => {
  // --- Piccola geometria in metri (va bene per distanze brevi) ---
  const M_LAT = 111320;
  function inMetri(p, origine) {
    const mLon = M_LAT * Math.cos(origine[1] * Math.PI / 180);
    return [(p[0] - origine[0]) * mLon, (p[1] - origine[1]) * M_LAT];
  }
  function distanzaDaSegmento(p, a, b) {
    const dx = b[0] - a[0], dy = b[1] - a[1];
    const l2 = dx * dx + dy * dy;
    let t = l2 ? ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / l2 : 0;
    t = Math.max(0, Math.min(1, t));
    return Math.hypot(p[0] - (a[0] + t * dx), p[1] - (a[1] + t * dy));
  }

  // Punto del percorso a una certa distanza dall'inizio (in metri).
  function puntoA(coord, progressivo, metri) {
    metri = Math.max(0, Math.min(metri, progressivo[progressivo.length - 1]));
    let i = 1;
    while (i < progressivo.length - 1 && progressivo[i] < metri) i++;
    const tratto = progressivo[i] - progressivo[i - 1] || 1;
    const t = (metri - progressivo[i - 1]) / tratto;
    const a = coord[i - 1], b = coord[i];
    return [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t];
  }

  // Per ogni svolta (e per la partenza): un punto dentro la via nuova
  // e la direzione del percorso in quel punto.
  function puntiDaControllare(risultato) {
    const { coordinate: coord, progressivo, svolte } = risultato;
    const totale = progressivo[progressivo.length - 1];
    const inizi = [0, ...svolte.map((s) => s.km)];
    return inizi.map((inizio, n) => {
      const fine = n < svolte.length ? svolte[n].km : totale;
      const dopo = Math.min(25, Math.max(3, (fine - inizio) / 2));
      const m = inizio + dopo;
      return {
        punto: puntoA(coord, progressivo, m),
        prima: puntoA(coord, progressivo, m - 5),
        poi: puntoA(coord, progressivo, m + 5),
      };
    });
  }

  // Sceglie la via più vicina che va nella stessa direzione del percorso.
  function scegliVia(controllo, vie) {
    const o = controllo.punto;
    const p = [0, 0];
    const d = inMetri(controllo.poi, o), d0 = inMetri(controllo.prima, o);
    const dir = [d[0] - d0[0], d[1] - d0[1]];
    const lDir = Math.hypot(dir[0], dir[1]) || 1;

    let migliore = null, punteggio = Infinity;
    for (const via of vie) {
      if (!via.geometry) continue;
      const g = via.geometry.map((n) => inMetri([n.lon, n.lat], o));
      for (let i = 1; i < g.length; i++) {
        const dist = distanzaDaSegmento(p, g[i - 1], g[i]);
        if (dist > 20) continue;
        const s = [g[i][0] - g[i - 1][0], g[i][1] - g[i - 1][1]];
        const lS = Math.hypot(s[0], s[1]) || 1;
        const allineamento = Math.abs((s[0] * dir[0] + s[1] * dir[1]) / (lS * lDir));
        const voto = dist + (1 - allineamento) * 30;
        if (voto < punteggio) { punteggio = voto; migliore = via.tags.name; }
      }
    }
    return migliore;
  }

  // --- Nominatim, se Overpass non risponde ---
  async function chiediNominatim(punto) {
    try {
      await Mappa.aspettaTurno();
      const url = new URL("https://nominatim.openstreetmap.org/reverse");
      url.searchParams.set("lon", punto[0]);
      url.searchParams.set("lat", punto[1]);
      url.searchParams.set("format", "jsonv2");
      url.searchParams.set("zoom", "17"); // livello "via"
      url.searchParams.set("accept-language", "it");
      const r = await fetch(url);
      if (!r.ok) return null;
      const a = (await r.json()).address || {};
      const nome = a.road || a.pedestrian || a.square || a.cycleway || a.footway || null;
      // Scarta i codici senza senso, per esempio "1_33051".
      return nome && /[a-zà-ù]{3}/i.test(nome) && !nome.includes("_") ? nome : null;
    } catch {
      return null;
    }
  }

  // Restituisce un elenco di nomi: [partenza, svolta 1, svolta 2, …]
  // vie: le vie trovate da Osm.chiedi, oppure null se Overpass non ha risposto.
  // ancoraValido() dice se nel frattempo è partito un calcolo nuovo.
  async function trova(risultato, vie, ancoraValido = () => true) {
    const controlli = puntiDaControllare(risultato);
    if (vie) return controlli.map((c) => scegliVia(c, vie));
    const nomi = [];
    for (const c of controlli) {
      if (!ancoraValido()) return nomi;
      nomi.push(await chiediNominatim(c.punto));
    }
    return nomi;
  }

  // "Via dei Partigiani" → "via dei Partigiani", per scrivere "gira a destra in via dei Partigiani".
  const TIPI_DI_VIA = [
    "via", "viale", "corso", "piazza", "piazzale", "piazzetta", "largo", "vicolo",
    "strada", "galleria", "ponte", "alzaia", "ripa", "bastioni", "passaggio",
    "cavalcavia", "sottopasso", "rotonda", "stradone", "ciclabile", "pista",
  ];
  function scritta(nome) {
    const primo = nome.split(" ")[0];
    if (TIPI_DI_VIA.includes(primo.toLowerCase())) {
      return primo.toLowerCase() + nome.slice(primo.length);
    }
    return nome;
  }

  // --- Codice della strada in bici ---
  // La strada su cui arrivi alla svolta (circa 25 metri prima) è grande o veloce?
  // Statali e superstrade, strade principali, limite di 60 km/h o più, 2 corsie o più per senso di marcia.
  function pericolosa(t) {
    const hw = (t.highway || "").replace(/_link$/, "");
    if (["motorway", "trunk", "primary"].includes(hw) || t.motorroad === "yes") return true;
    const limite = parseInt(t.maxspeed, 10) || 0;
    if (limite >= 60) return true;
    const corsie = parseInt(t.lanes, 10) || 0;
    const avanti = parseInt(t["lanes:forward"], 10) || 0;
    const sensoUnico = ["yes", "true", "1", "-1"].includes(t.oneway);
    return avanti >= 2 || (sensoUnico && corsie >= 2) || (!sensoUnico && corsie >= 4);
  }

  const NON_STRADE = ["footway", "path", "cycleway", "steps", "service", "track", "corridor", "platform", "pedestrian"];

  // In bici, alle svolte da una strada grande: s.grande = "indiretta" (a sinistra) o "destra-grande" (a destra).
  // La frase diventa "mantieni la destra fino all'incrocio. Lì fermati e gira a sinistra".
  function segnaStradeGrandi(risultato, vie) {
    const { coordinate: coord, progressivo, svolte } = risultato;
    for (const s of svolte) {
      delete s.grande;
      const a = s.angolo || 0;
      if (s.rotonda || Math.abs(a) < 25 || !vie) continue;
      const qui = puntoA(coord, progressivo, s.km - 25);
      let migliore = null, dMin = 15;
      for (const v of vie) {
        const t = v.tags || {};
        if (!t.highway || NON_STRADE.includes(t.highway)) continue;
        const g = v.geometry.map((x) => inMetri([x.lon, x.lat], qui));
        for (let j = 1; j < g.length; j++) {
          const d = distanzaDaSegmento([0, 0], g[j - 1], g[j]);
          if (d < dMin) { dMin = d; migliore = t; }
        }
      }
      if (migliore && pericolosa(migliore)) s.grande = a < 0 ? "indiretta" : "destra-grande";
    }
  }

  return { puntiDaControllare, trova, scritta, puntoA, segnaStradeGrandi };
})();
