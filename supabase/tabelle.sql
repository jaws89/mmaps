-- MMaps – le tabelle del database (Supabase).
-- Da incollare una volta sola in Supabase: SQL Editor → New query → Run.
--
-- Ogni riga appartiene a chi l'ha creata ("utente").
-- Le protezioni (row level security) fanno vedere e cambiare
-- a ognuno solo le proprie righe. Senza accesso non si vede niente.

-- I percorsi salvati ("Cliente Rossi")
create table if not exists public.percorsi (
  id          uuid primary key default gen_random_uuid(),
  utente      uuid not null default auth.uid() references auth.users on delete cascade,
  nome        text not null check (char_length(nome) between 1 and 60),
  creato      timestamptz not null default now(),
  partenza    jsonb not null,          -- { "punto": [lon, lat], "nome": "Casa" }
  arrivo      jsonb not null,
  impostazioni jsonb not null,         -- { "cursore": 35, "parchi": false }
  svolte      integer not null,        -- quante svolte vere
  lunghezza   integer not null,        -- metri
  dati        jsonb not null           -- linea, svolte, riferimenti e frasi
);

-- I luoghi preferiti ("Casa", "Ufficio")
create table if not exists public.preferiti (
  id      uuid primary key default gen_random_uuid(),
  utente  uuid not null default auth.uid() references auth.users on delete cascade,
  nome    text not null check (char_length(nome) between 1 and 20),
  punto   jsonb not null,
  creato  timestamptz not null default now()
);

-- Le note personali ("il cancello rosso")
create table if not exists public.note (
  id      uuid primary key default gen_random_uuid(),
  utente  uuid not null default auth.uid() references auth.users on delete cascade,
  testo   text not null check (char_length(testo) between 1 and 40),
  punto   jsonb not null,
  creato  timestamptz not null default now()
);

-- L'indirizzo del preferito ("Via dei Partigiani 5"), per mostrarlo nei suggerimenti.
alter table public.preferiti add column if not exists indirizzo text
  check (indirizzo is null or char_length(indirizzo) <= 120);

-- Protezioni: ognuno vede e cambia solo le sue righe.
alter table public.percorsi  enable row level security;
alter table public.preferiti enable row level security;
alter table public.note      enable row level security;

drop policy if exists "solo le mie righe" on public.percorsi;
drop policy if exists "solo le mie righe" on public.preferiti;
drop policy if exists "solo le mie righe" on public.note;

create policy "solo le mie righe" on public.percorsi
  for all to authenticated
  using (utente = (select auth.uid())) with check (utente = (select auth.uid()));
create policy "solo le mie righe" on public.preferiti
  for all to authenticated
  using (utente = (select auth.uid())) with check (utente = (select auth.uid()));
create policy "solo le mie righe" on public.note
  for all to authenticated
  using (utente = (select auth.uid())) with check (utente = (select auth.uid()));

-- Il sito può usare le tabelle solo dopo l'accesso (le protezioni sopra decidono quali righe).
grant select, insert, update, delete on public.percorsi, public.preferiti, public.note to authenticated;
revoke all on public.percorsi, public.preferiti, public.note from anon;

-- Per elencare in fretta i percorsi, dal più nuovo.
create index if not exists percorsi_utente_creato on public.percorsi (utente, creato desc);
create index if not exists preferiti_utente on public.preferiti (utente);
create index if not exists note_utente on public.note (utente);

-- I telefoni dove mandare le notifiche "Nuovo percorso" (il "numero" Firebase di ogni telefono).
create table if not exists public.dispositivi (
  id         uuid primary key default gen_random_uuid(),
  utente     uuid not null default auth.uid() references auth.users on delete cascade,
  token      text not null unique,
  aggiornato timestamptz not null default now()
);
alter table public.dispositivi enable row level security;
drop policy if exists "solo le mie righe" on public.dispositivi;
create policy "solo le mie righe" on public.dispositivi
  for all to authenticated
  using (utente = (select auth.uid())) with check (utente = (select auth.uid()));
grant select, insert, update, delete on public.dispositivi to authenticated;
revoke all on public.dispositivi from anon;

-- "Elimina utente" dall'app: cancella il tuo account e, a cascata, tutte le tue righe.
-- Ognuno può cancellare solo sé stesso (auth.uid()).
create or replace function public.elimina_utente()
returns void language plpgsql security definer set search_path = '' as $$
begin
  if auth.uid() is null then raise exception 'non autenticato'; end if;
  delete from auth.users where id = auth.uid();
end;
$$;
revoke all on function public.elimina_utente() from public, anon;
grant execute on function public.elimina_utente() to authenticated;
