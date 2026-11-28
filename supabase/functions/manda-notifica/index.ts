// MMaps – "manda-notifica": avvisa il telefono quando il sito manda un percorso.
//
// Il sito, dopo "Manda al telefono", chiama questa funzione con l'id del percorso.
// La funzione:
//   1. controlla chi sei (il tuo accesso) e che il percorso sia tuo;
//   2. prende i "numeri" Firebase dei tuoi telefoni (tabella dispositivi);
//   3. chiede a Firebase di mandare a ogni telefono "Nuovo percorso: <nome>".
//
// Serve un segreto su Supabase: FCM_SERVICE_ACCOUNT, con il file JSON del "service account" di Firebase.
// Il segreto lo mette solo Francesco, dal pannello di Supabase: non è scritto qui.

import { createClient } from "npm:@supabase/supabase-js@2";

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function risposta(corpo: unknown, stato = 200) {
  return new Response(JSON.stringify(corpo), { status: stato, headers: { ...CORS, "Content-Type": "application/json" } });
}

// --- Firebase: un "pass" valido un'ora, firmato con la chiave del service account ---
function base64url(dati: ArrayBuffer | string): string {
  const byte = typeof dati === "string" ? new TextEncoder().encode(dati) : new Uint8Array(dati);
  let s = "";
  for (const b of byte) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function pemInByte(pem: string): ArrayBuffer {
  const b64 = pem.replace(/-----[^-]+-----/g, "").replace(/\s+/g, "");
  const s = atob(b64);
  const byte = new Uint8Array(s.length);
  for (let i = 0; i < s.length; i++) byte[i] = s.charCodeAt(i);
  return byte.buffer;
}

async function passFirebase(sa: { client_email: string; private_key: string; token_uri?: string }) {
  const ora = Math.floor(Date.now() / 1000);
  const indirizzo = sa.token_uri ?? "https://oauth2.googleapis.com/token";
  const testa = base64url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const corpo = base64url(JSON.stringify({
    iss: sa.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: indirizzo,
    iat: ora,
    exp: ora + 3600,
  }));
  const chiave = await crypto.subtle.importKey(
    "pkcs8", pemInByte(sa.private_key), { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"]);
  const firma = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", chiave, new TextEncoder().encode(`${testa}.${corpo}`));
  const r = await fetch(indirizzo, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: `${testa}.${corpo}.${base64url(firma)}`,
    }),
  });
  if (!r.ok) throw new Error("firebase pass " + r.status);
  return (await r.json()).access_token as string;
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: CORS });

  // 1. Chi sei? Usiamo il tuo accesso: le protezioni del database valgono anche qui.
  // Chiave pubblica: quella del progetto (la stessa del sito, non è segreta).
  const pubblica = Deno.env.get("SUPABASE_ANON_KEY") || "sb_publishable_ste2i-YXJCmkhYCBVI2pkQ_lf5JKfAN";
  const db = createClient(Deno.env.get("SUPABASE_URL")!, pubblica, {
    global: { headers: { Authorization: req.headers.get("Authorization") ?? "" } },
  });
  const { data: { user } } = await db.auth.getUser();
  if (!user) return risposta({ errore: "accesso mancante" }, 401);

  const { percorso_id } = await req.json().catch(() => ({}));
  if (!percorso_id) return risposta({ errore: "percorso mancante" }, 400);
  const { data: percorso } = await db.from("percorsi").select("id, nome").eq("id", percorso_id).single();
  if (!percorso) return risposta({ errore: "percorso non trovato" }, 404);

  // 2. I tuoi telefoni
  const { data: telefoni } = await db.from("dispositivi").select("id, token");
  if (!telefoni?.length) return risposta({ mandati: 0, nota: "nessun telefono registrato" });

  // 3. Firebase
  const segreto = Deno.env.get("FCM_SERVICE_ACCOUNT");
  if (!segreto) return risposta({ errore: "manca il segreto FCM_SERVICE_ACCOUNT" }, 500);
  const sa = JSON.parse(segreto);
  const pass = await passFirebase(sa);

  let mandati = 0;
  for (const t of telefoni) {
    const r = await fetch(`https://fcm.googleapis.com/v1/projects/${sa.project_id}/messages:send`, {
      method: "POST",
      headers: { Authorization: `Bearer ${pass}`, "Content-Type": "application/json" },
      body: JSON.stringify({
        message: {
          token: t.token,
          // Solo "dati": la notifica la mostra l'app, con il suo stile e il tocco che apre il percorso.
          data: { percorso_id: percorso.id, nome: percorso.nome },
          android: { priority: "high" },
        },
      }),
    });
    if (r.ok) mandati++;
    // Un telefono che non esiste più (app tolta): lo cancelliamo.
    else if (r.status === 404 || r.status === 400) await db.from("dispositivi").delete().eq("id", t.id);
  }
  return risposta({ mandati });
});
