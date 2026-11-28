// MMaps – il collegamento al database (Supabase).
//
// Con l'accesso: percorsi, preferiti e note stanno nel database,
// uguali sul Mac, sul sito online e (dalla fase 5) sul telefono.
// Senza accesso: preferiti e note restano in questo browser, come prima.
// Al primo accesso, quelli rimasti nel browser passano nel database.

const Archivio = (() => {
  // Indirizzo del progetto e chiave PUBBLICA: è fatta per stare nel sito.
  // Le protezioni del database (row level security) fanno vedere a ognuno solo le sue righe.
  const INDIRIZZO = "https://exdwnfjdolonydyqhcmr.supabase.co";
  const CHIAVE_PUBBLICA = "sb_publishable_ste2i-YXJCmkhYCBVI2pkQ_lf5JKfAN";

  const db = supabase.createClient(INDIRIZZO, CHIAVE_PUBBLICA);
  let utente = null;
  const ascoltatori = [];

  db.auth.onAuthStateChange((_evento, sessione) => {
    const nuovo = sessione ? sessione.user : null;
    if ((nuovo && nuovo.id) !== (utente && utente.id)) {
      utente = nuovo;
      // Fuori dal giro di onAuthStateChange, come consiglia Supabase.
      setTimeout(() => ascoltatori.forEach((f) => f(utente)), 0);
    }
  });

  async function avvia() {
    const { data } = await db.auth.getSession();
    utente = data.session ? data.session.user : null;
    return utente;
  }
  function quandoCambia(funzione) { ascoltatori.push(funzione); }
  function chi() { return utente; }

  // Manda l'email con il link per entrare. Il link riporta a questa stessa pagina.
  async function mandaLink(email) {
    const { error } = await db.auth.signInWithOtp({
      email,
      options: { emailRedirectTo: location.origin + location.pathname },
    });
    if (error) throw error;
  }
  async function esci() {
    await db.auth.signOut();
  }

  // --- Liste semplici: preferiti e note ---
  // campi: le colonne oltre a "id" (per esempio "nome, punto").
  function lista(tabella, chiaveLocale, campi) {
    let righe = [];
    const colonne = "id, " + campi;

    function locali() {
      try {
        // Le righe vecchie dei preferiti non avevano un id: gliene diamo uno.
        return (JSON.parse(localStorage.getItem(chiaveLocale)) || [])
          .map((r, i) => ({ ...r, id: String(r.id ?? "locale-" + i) }));
      } catch {
        return [];
      }
    }
    function salvaLocali() {
      localStorage.setItem(chiaveLocale, JSON.stringify(righe));
    }

    async function carica() {
      if (!utente) {
        righe = locali();
        return righe;
      }
      // Primo accesso: sposta nel database quello che era rimasto nel browser.
      const vecchie = locali();
      if (vecchie.length) {
        const daCopiare = vecchie.map(({ id, ...resto }) => resto);
        const { error } = await db.from(tabella).insert(daCopiare);
        if (!error) localStorage.removeItem(chiaveLocale);
      }
      const { data, error } = await db.from(tabella).select(colonne).order("creato");
      if (error) throw error;
      righe = data;
      return righe;
    }

    async function aggiungi(riga) {
      if (!utente) {
        const nuova = { id: String(Date.now()), ...riga };
        righe = [...righe, nuova];
        salvaLocali();
        return nuova;
      }
      const { data, error } = await db.from(tabella).insert(riga).select(colonne).single();
      if (error) throw error;
      righe = [...righe, data];
      return data;
    }

    async function togli(id) {
      if (utente) {
        const { error } = await db.from(tabella).delete().eq("id", id);
        if (error) throw error;
      }
      righe = righe.filter((r) => r.id !== id);
      if (!utente) salvaLocali();
    }

    return { carica, aggiungi, togli, righe: () => righe };
  }

  const preferiti = lista("preferiti", "mmaps-preferiti", "nome, punto, indirizzo");
  const note = lista("note", "mmaps-note", "testo, punto");

  // --- Percorsi salvati (solo con l'accesso) ---
  const percorsi = {
    async elenca() {
      const { data, error } = await db.from("percorsi")
        .select("id, nome, creato, svolte, lunghezza")
        .order("creato", { ascending: false });
      if (error) throw error;
      return data;
    },
    async salva(percorso) {
      const { data, error } = await db.from("percorsi").insert(percorso).select("id").single();
      if (error) throw error;
      return data.id;
    },
    async apri(id) {
      const { data, error } = await db.from("percorsi").select("*").eq("id", id).single();
      if (error) throw error;
      return data;
    },
    async cancella(id) {
      const { error } = await db.from("percorsi").delete().eq("id", id);
      if (error) throw error;
    },
    // Avvisa il telefono: "Nuovo percorso". Restituisce quanti telefoni ha avvisato.
    async avvisaTelefono(id) {
      const { data, error } = await db.functions.invoke("manda-notifica", { body: { percorso_id: id } });
      if (error) throw error;
      return data && data.mandati || 0;
    },
  };

  return { avvia, quandoCambia, chi, mandaLink, esci, preferiti, note, percorsi };
})();
