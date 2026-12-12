# Backlog — cose da fare un giorno

Questa lista esiste perché una futura analisi ("cerca problemi nella repo") ritrovi
il lavoro noto-pendente invece di riscoprirlo. Ogni voce dice *cosa*, *perché è
ferma* e *da dove partire*. Ordinate per valore/costo. Le decisioni "non si fa"
stanno in `CONVENTIONS.md` (Non-goals: i18n multi-lingua, layout adaptive) — qui
solo cose vive.

## Serve il telefono

Consegna Phase 210 (12 dicembre 2026): su richiesta dell'utente si procede al
commit e alla sola installazione debug con backup verificato. Le verifiche su
telefono elencate qui restano aperte e sono rimandate; l'installazione non le valida.

- [ ] **Smoke Phase 208–209**: registrazione/RPE con errori di I/O, Back rapido e
      salvataggi tra schermate (V01), reconnect Polar/readiness e callback concorrenti
      (V02), unità/accuracy bilancia (V03), timeout e conferma sottoscrizione GATT.
      Vedi `AUDIT-2026-12-12.md`; test JVM e build debug non sostituiscono queste prove.

- [ ] **Smoke release + sync reale combinati.** Self-test 10/10 su R8 fatto (Phase
      180); il sync reale è stato fatto sul debug, mai dalla release. Rifare
      `assembleRelease` → firma → backup → install → self-test → un invio vero.
- [ ] **Sessione vera con Polar + bilancia** (`docs/polar/testing-checklist.md`),
      incl. verifica visiva UI inglese (overflow), slider beep col preview,
      traversata TalkBack degli stepper.
- [ ] **Major dipendenze sul device.** Coil 2→3, OkHttp 4→5, security-crypto
      1.0.0→1.1.x: non aggiornate alla cieca perché toccano foto/rete/Keystore.
      Dopo il bump, rigenerare `verification-metadata.xml` e rifare lo smoke.
      Phase 210 ha applicato OkHttp 4.12.1 e vincoli security alle transitive senza
      cambiare SDK Polar o formato dello store. Priorità a lettura dello store
      cifrato esistente/riavvio/token prima di Security Crypto 1.1 o migrazione API.
- [ ] **Smoke dipendenze Phase 210:** Core/Compose patch, Navigation, WorkManager,
      Browser, Guava Android, Gson, Protobuf Lite e Commons IO: navigazione/Back,
      picker/layout, YouTube, sync con vincoli rete, Health Connect e Polar (live e
      trasferimenti). Compilazione e test JVM passano, non sostituiscono Android.
      Ultime versioni Activity/Lifecycle/Compose/Hilt/AGP e strumenti baseline/test
      valutate e rinviate con criteri in `LINT-2026-12-12.md`; non aggiornare tutto
      insieme solo per azzerare il contatore lint.
- [ ] **Split collector HeartRateScreen.** Oggi ricompone tutto a ~1Hz; prima
      misurare i tempi di ricomposizione sul telefono, poi splittare i collector
      solo se serve (senza misure è speculazione).

## Codice (fattibile senza telefono)

- [ ] **ECG multisegmento, formato condiviso col server.** Phase 208 conserva il
      primo segmento continuo dopo un restart per evitare troncatura e timestamp
      falsi. Per registrare/inviare tutti i segmenti servono un formato con gap e
      supporto in `MyGymApp_server`; non concatenare né inserire campioni fittizi.
- [x] **Verifiche locali audit, Phase 209**: riprodotti e corretti exit-save tardivo
      sullo stesso slot (V01), refresh concorrenti Home (V04), EOF/budget restore
      (V07). Gate Back e retry verificati su JVM; resta lo smoke UI sopra.

- [ ] **Merge UI nel restore.** Oggi l'overwrite salva in `gymdata/_conflicts/<ts>/`
      e conta gli "overwritten" (Phase 172): manca la schermata di scelta riga per
      riga (tieni il mio / tieni il suo). Vedi `BACKUP.md` §3.6/§5.
- [ ] **Equivalenza switch nel picker e nel superset.** Phase 205 mostra il carico
      per eguagliare il tonnellaggio solo *dopo* lo switch e solo nella scheda forza
      singola (`equivalenceHint`): mancano il suggerimento per-riga nel picker
      filtrato (serve il target per-set nell'`ExercisePicker` route) e l'equivalenza
      per-membro nel superset. Vedi `CONVENTIONS.md` § Switch exercise.
- [ ] **+ Add set nel superset.** Phase 205 lo aggiunge a forza singola e stretch;
      la catena superset (2–3 membri con `setIndex` condiviso) richiede add/remove
      per-membro in `SupersetViewModel` + UI. Stessa regola: proposta grigia,
      append subito su disco, stime ricalcolate al completamento.
- [ ] **Process-death: timer in corso.** Bozze testi/set/RPE fatte (Phase 151,
      179); i countdown attivi ripartono da capo e il blocco cardio aperto si
      chiude dal disco per disegno — documentato, non dimenticato.

## Ricorrente

- [ ] **Regen baseline** dopo refactor grossi del cold-start o bump dipendenze:
      `scripts/generate-baseline-profile.sh` (mai a mano), poi commit del profilo.
- [ ] **Dipendenze minori/renovate**: bump + regen verification-metadata
      (`CONVENTIONS.md` § Dependency verification) + CI verde.
      Prima revisione completa eseguita in Phase 210, incluse quattro transitive
      con advisory; decisioni/versioni e limiti della verifica in `LINT-2026-12-12.md`.
