# Changelog

Historical phase log. The most recent commits live in `git log` — this file captures the high-level milestones and the intent behind them.

## Phase 221 — Riquadro cronometro e range rep simmetrico nei superset

Nelle schermate stretching e superset il cronometro e il suo START/STOP stanno in un riquadro con bordo grigio, più stretto dello schermo, così si capisce a cosa si riferisce il pulsante (`StopwatchBox`, condiviso dalle due schermate). Nei superset, per gli esercizi con sole rep (corpo libero), range e counter sono affiancati in due metà uguali e con lo stesso corpo testo; con rep e peso il range resta centrato sopra, come nella schermata dell'esercizio singolo, che non cambia. "+ Add set" e "- Remove" sono grigi. Solo layout, nessun test nuovo. Suite verde (JDK 21).

## Phase 220 — Archivio cifrato del server ricreato dopo una reinstallazione

Dal 10/10/2026 indirizzo e token del server erano salvati in chiaro: la rigenerazione del baseline profile aveva disinstallato l'app (cancellando la chiave Keystore) e `restore-prefs.sh` aveva rimesso il vecchio `sync_config_enc.xml`, ormai illeggibile. L'app ripiegava sul file in chiaro a ogni avvio senza mai rimuovere quello rotto. Ora `SyncConfigRepository` lo elimina e lo ricrea dal file in chiaro, che cancella solo dopo aver riletto i valori copiati; se il file in chiaro non contiene la configurazione non elimina nulla, perché l'errore potrebbe essere temporaneo. `restore-prefs.sh` non ripristina più il file cifrato. Test su copia e casi di errore.

## Phase 219 — Fine sessione senza attese, controlli solo all'apertura dell'app

A fine sessione l'app invia i dati e mostra solo la conferma del server; il confronto completo di tutti i file non parte più in quel momento. Rimossi i cinque lavori periodici che si attivavano ogni 4 ore, cancellando anche quelli già programmati dalle versioni precedenti. Al loro posto `AppOpenSync` lavora quando l'app viene aperta: cerca le sessioni registrate ma mai accodate, invia ciò che è in coda, confronta tutto col server e ricarica i file mancanti; non riparte se l'ultimo controllo ha meno di 30 minuti. Avvisa con una notifica solo per conflitti o file non recuperabili, senza ripeterla se i problemi sono gli stessi. I tentativi dopo un invio fallito si fermano dopo circa 15 minuti: i dati restano in coda fino alla prossima apertura. Options mostra data ed esito dell'ultimo controllo. `collectBackupInventory` esclude le sessioni recenti non ancora registrate: ripararle durante l'allenamento avrebbe messo sul server una copia parziale e fatto rifiutare come conflitto quella finale (rischio già presente con "Verify & Repair"). Quando Android interrompe un invio a metà (3 fine sessione su 13 a dicembre), `InterruptedSendRestarter` lo fa ripartire subito invece di attendere i 30 secondi di WorkManager, e registra il motivo in `app.log`; `SyncWorker` non scambia più l'interruzione per un file mancante. Test su inventario, filtro delle notifiche, intervallo, limite dei tentativi e invii interrotti.

## Phase 218 — Variazione 0% in grigio

Durante la sessione, le variazioni di tonnellaggio (T) e massimale (RM) mostrate come 0% sono grigie invece che rosse. Conta il valore arrotondato: anche +0,3% o -0,3% si leggono 0% e restano grigi (`displayedChangeSign`, con test).

## Phase 217 — Backup: falso conflitto sulle assenze

"Verify & Repair" caricava i file mancanti senza registrarli nel ledger: `_absences.yaml`, riparato così il 22/12, non aveva un hash confermato e la modifica successiva veniva rifiutata dal server come conflitto. Ora `BackupVerifier` registra con `RepoLedgerRepository.confirmOnServer` l'hash di ogni esercizio, routine e file assenze che coincide col server. Anche `markSent` conserva l'hash consegnato quando il file cambia durante l'invio, altro caso che portava allo stesso conflitto. Nel riepilogo le righe informative sugli ECG presenti solo sul server non sono più rosse. Un conflitto già presente va risolto una volta da Options con "USE PHONE VERSIONS". Aggiunti tre test in `RepoLedgerRepositoryTest`. Suite verde (JDK 21).

## Phase 216 — Assenza per lavoro

Il lavoro è un nuovo motivo per saltare un allenamento, selezionabile con un'icona a valigetta e visibile anche nello storico. Il motivo viene salvato e sincronizzato insieme agli altri.

## Phase 215 — Invio incrementale e verifica sicura del backup

Send conserva le ricevute e accoda solo file nuovi o modificati, mostrando code, errori e tempi. L'app e il server confrontano l'ultimo hash confermato prima di aggiornare o cancellare; i conflitti non sovrascrivono dati e possono essere risolti esplicitamente scegliendo la copia del telefono o ripristinando quella del server. Verify & Repair richiede un manifest ricalcolato, verifica sessioni, esercizi, routine, readiness, pesate ed ECG e ripristina solo file mancanti tramite creazione condizionale; segnala gli ECG senza copia locale non verificabili o mancanti. Le ricevute ECG nuove conservano anche l'hash non compresso. Il server controlla l'esistenza dei file grezzi prima di rispondere duplicate, protegge tombstone e scritture concorrenti; restore non sovrascrive se non riesce a salvare la copia precedente. Richiede l'aggiornamento coordinato del server prima dell'app. Rimossi anche i divisori orizzontali tra set nelle schermate forza e stretching.

## Fix — Backup di fine sessione: l'ultima sessione risultava sempre non inviata

Il controllo backup del riepilogo partiva all'apertura della schermata, in parallelo all'upload della sessione fatto da `SyncWorker`, e leggeva il manifest del server prima che la sessione arrivasse: il box segnava sempre "N-1/N sessioni allineate" con la sessione appena finita fra le diverse (log del 15 e 16/12: sessione `stored` e verifica nello stesso secondo; il manifest letto dopo conteneva tutte le 55 sessioni con hash identico). Ora `SessionProgressViewModel` aspetta, fino a 60 s, che la riga del ledger di quella sessione sia `SENT` o `FAILED` prima di avviare `BackupVerifier`. Aggiunto test su `SessionSyncStatus.isSettled`.

## Phase 214 — Routine: anteprima del trascinamento e giorni vuoti

Nella lista routine la maniglia è vicina al bordo sinistro della scheda, mentre il nome resta nella stessa posizione; le schede sotto un giorno non ripetono il giorno (resta solo per le routine non attive, che non hanno intestazione). Durante il trascinamento la scheda si sposta subito nel giorno sotto il dito e le altre scorrono per farle posto; la destinazione è la sezione che contiene il centro della scheda (dall'intestazione del giorno a quella successiva), calcolata da `dropTargetDay` con test dedicati. L'elemento trascinato resta fissato con `LocalPinnableContainer` così il gesto non si interrompe se l'anteprima lo porta fuori schermo, e `moveToDay` aggiorna lo stato prima della scrittura per evitare il rimbalzo al rilascio. I giorni vuoti mostrano uno spazio "Rest" alto quanto una scheda in cui rilasciare una routine.

## Phase 213 — Difficoltà sessione con text faces

Il prompt obbligatorio "How hard was this session?" non mostra più dieci chip da 0 a 9 ma cinque text faces su una riga, senza parole: `(^‿^)` `(•_•)` `(°ロ°)` `(>_<)` `(x_x)`. Come per il sonno non c'è riquadro: la faccia scelta si illumina (colore, grassetto, ingrandita, alone del suo colore) e le altre restano grigie. Il colore segue l'intensità (azzurro, verde, giallo, rosso, magenta) invece di bene/male. Ogni faccia salva un valore della scala di Foster esistente (2, 4, 6, 8, 9), quindi `sessionRpe`, `sessionLoad`, server e storico restano invariati; una bozza ripristinata con un vecchio valore senza faccia corrispondente non risulta selezionata e va scelta di nuovo. Aggiunti test sulla mappatura.

## Phase 212 — Routine: tocco e trascinamento distinti

Le intestazioni dei giorni e lo spazio fino alla prima scheda sono stati compattati. Le routine attive si trascinano subito dalla maniglia dedicata, con l'intera scheda sotto il dito; il tocco sul resto della scheda apre l'editor e l'interruttore resta l'unico controllo che cambia lo stato attivo. L'editor conserva il flag `enabled` della routine esistente nel salvataggio: aprire e uscire da una routine disattivata non la riattiva più. Aggiunto un test di regressione per il salvataggio di routine disattivate.

## Phase 211 — Trascinamento e filtri più compatti

Nell'editor routine le maniglie degli esercizi e dei superset avviano il trascinamento senza attesa da pressione prolungata; aumentata l'area della maniglia, spostato il titolo degli esercizi a destra, ridotti gli spazi delle schede e tolta l'etichetta "Rep range:". Nella lista routine il trascinamento mostra l'intera scheda e la destinazione usa la sovrapposizione con intestazioni e schede dei giorni, con intestazioni più ampie. Nella lista esercizi il filtro per parte del corpo è la sola emoji 🦵 accanto alla stella, mostra lo stato selezionato e apre le scelte solo al tocco; il suggerimento "Search exercises" scompare quando il campo riceve il focus. Verificati compilazione e test JVM; installazione debug con backup verificato sul telefono.

## Phase 210 — Revisione dei warning lint e aggiornamenti compatibili

Esaminati tutti gli 83 warning lint e l'informazione aggiuntiva, distinguendo duplicati, stile, configurazione, falso positivo e aggiornamenti. KTX per preferenze/URI/bitmap mantenendo le scritture asincrone, Modifier primo parametro opzionale in cinque composable e stato Float specializzato. Manifest con esclusione backup esplicita anche prima di Android 12 e annotazione mirata del flag BLE disponibile da API 31; icona adattiva senza qualifier ridondante e supporto monocromatico, rimossa la risorsa cronometro inutilizzata. Soppresso soltanto il falso positivo documentato che tratta `Context.stopService(Intent)` come rimozione di callback. Aggiornati Core 1.16.0, BOM Compose 2025.03.01 (patch UI 1.7.8, Material3 resta 1.3.1), Navigation 2.8.9, WorkManager 2.10.4 e Browser 1.10.0; OkHttp 4.12.1 include la correzione sui certificati intermedi compromessi senza migrazione a 5.x. La scansione OSV del runtime ha individuato advisory in quattro transitive: vincoli compatibili per Gson 2.10.1, Guava 33.7.2-android, Protobuf Lite 3.25.8 e Commons IO 2.16.1, con test sui messaggi precompilati Polar, annidamento Protobuf ostile e round-trip Gson; AtomicFiles riserva il temporaneo con createTempFile al posto di Thread.id deprecato, verificato con scrittori concorrenti. Checksum dipendenze aggiornati, valutazione delle versioni e dei rischi residui in `docs/LINT-2026-12-12.md`; i salti di toolchain, lifecycle/back, storage cifrato e test strumentati restano tracciati con verifiche specifiche. Nessuna installazione o modifica ai dati del telefono.

## Phase 209 — Verifica locale dei rischi residui dell'audit

Riprodotti sei scenari fallenti: salvataggio tardivo della visita precedente allo stesso slot, due race nel refresh Home e tre casi di tar incompleto accettato come successo parziale. Back di forza/stretch/superset/cardio attende ora il salvataggio su disco con evento one-shot, gate condiviso con il completamento ed errore riprovabile; il repository scarta snapshot di visite precedenti tramite `startedAt`. Home riserva il job sotto lock e pubblica soltanto dalla generazione corrente, anche se il vecchio load ignora la cancellazione. Restore con checksum/EOF/PAX UTF-8/CRC gzip verificati, budget sui byte decompressi e parti multipart, fallback manifest a batch applicati prima del download successivo e divisione adattiva soltanto per superamento budget; file singoli fuori limite contati come falliti. Il decoder bilancia scarta unità sconosciute invece di convertirle implicitamente in kg. Aggiunte regressioni JVM e aggiornati contratti, audit e backlog; threading reale Polar, pacchetti/accuracy bilancia e lifecycle UI restano da verificare su hardware. La registrazione ECG multisegmento richiede ancora un protocollo condiviso col server. Verifica locale con JDK 21, senza installazioni o invii al server.

## Phase 208 — Integrità sessioni, sync e restore dopo audit

Correzioni dell'audit del 12 dicembre: ricevute dei cinque ledger condizionate alla riga inviata, upload su snapshot immutabili, escaping YAML completo e recupero delle sessioni registrate tra save ed enqueue; finalizzazione attesa sotto il mutex dei risultati e registrazione senza evento di successo in caso di errore. Rename esercizi/routine con commit della nuova copia prima di eliminare l'originale; restore con reload dei cataloghi, invalidazione/reindex dello storico e conteggio dei download mancanti o corrotti; statistiche mancanti ricostruite dall'intera storia. `SaveOnce` rende gli editor single-flight e riprovabili dopo cancellazione/errore, `WorkoutRepository.updateSession` e il merge dei soli slot evitano sovrascritture tra schermate, le aggiunte/rimozioni di set forza/stretch sono ordinate su `clearScope` e attese prima del completamento. Bilancia con guard prima degli effetti, timeout e conferma CCCD; watchdog HR anche senza primo campione; riepilogo sync coerente con gli invii forzati e conferma prima del seed distruttivo delle pesate. ECG: writer e cancellazioni attesi realmente; al restart si conserva il primo segmento continuo, senza troncarlo o inventare continuità temporale (la ripresa multisegmento richiede supporto server). Lint completato scaricando le dipendenze mancanti: corretti i guard API del feedback aptico e la costante di ritorno GATT; il picker usa un job di ripetizione legato al gesto, cancellato anche quando uno scroll interrompe il long press. Aggiunti test di regressione per ledger, snapshot, restore, cache/PR, concorrenza, rename, salvataggi editor, HR, bilancia e cancellazione dei press; aggiornati audit, inventario state machine e documentazione. Suite verde (JDK 21).

## Phase 207 — Switch: ultimo set originale e sonno senza Polar

L'equivalenza dello switch forza usa l'ultimo set valido dell'ultima sessione dell'esercizio originale (contesto e load mode originali), con precedenza sullo storico del sostituto. Il badge confronta il lavoro svolto con quel riferimento per lo stesso numero di set registrati, evitando decrementi dovuti al diverso numero di set. Il selettore sonno è sempre visibile in Heart & Scale e salva il voto giornaliero anche senza Polar in `exercises/_sleep.md`; un'eventuale misurazione readiness incorpora quel voto. Aggiunti test per ultimo set, precedenza del suggerimento e persistenza giornaliera senza misurazioni.

## Phase 206 — Equivalenza switch bodyweight: reps per pareggiare il tonnellaggio

Dopo uno switch a un esercizio corpo libero senza storico i set si aprivano a 0 reps con un hint senza reps. Il peso bodyweight è fisso (bwLoadPercent% dell'ultima pesata, stessa materializzazione del completion), quindi la variabile libera sono le reps: l'hint ora mostra `setCount x suggestedReps = target` con `suggestedReps = repsForSameTonnage()` sul peso materializzato (ripiego sul centro del range senza pesata), e i set ereditano l'hint come proposta grigia via `resolveSetPrefill()` invece degli 0 — precedente e dati di sessione vincono comunque sull'hint. Il manuale resta simmetrico (reps fisse, peso suggerito). Test: `resolveSetPrefill` in `StrengthSetOpsTest`; suite verde (JDK 21).

## Phase 205 — Pairing che sopravvivono al reinstall, solo set cliccati, +set, equivalenza switch

Quattro richieste dall'uso quotidiano. (1) **Polar e bilancia sopravvivono al reinstall**: gli ID non vivono più solo in `SharedPreferences` (azzerate a ogni reinstall) — ogni set/forget è specchiato in `exercises/_devices.md` (stessa convenzione `_` di `_settings.md`: mai esercizio, mai vista SQL, ma dentro tar + backup server e `Ripristina`), e le prefs vuote si auto-riparano dal file al primo get e dopo il restore; "dimentica" propaga il tombstone al server. Restano fuori solo URL + token (Keystore, mai sul server). (2) **Complete = solo set cliccati**: forza/superset registrano solo i set con reps/peso toccati o confermati, stretch solo gli hold spuntati; il resto non viene più persistito (skippati = lista vuota, ghost-data guard) — il pre-fill resta affidato al sidecar, che avanza solo dai set reali. (3) **+ Add set**: forza singola e stretch hanno "Add/Remove set" (la riga eredita l'ultimo set come proposta grigia, rimovibile solo se intoccata, append subito su disco); al completamento la riga attiva mostra il conteggio reale e le stime `~m` si ricalcolano al tasso per-set. (4) **Equivalenza switch**: dopo una sostituzione, la scheda forza mostra il carico per eguagliare il tonnellaggio per-set dell'esercizio sostituito (reps = centro del suo rep-range, peso = `weightForSameTonnage` arrotondato su al mezzo chilo; solo target per bodyweight/assisted). Test: `DeviceBackupParserTest`, `weightForSameTonnage` in `TonnageMathTest`, `touchedStrengthIndices`/`midReps` in `StrengthSetOpsTest`; suite verde (JDK 21).

## Phase 204 — Tempo stimato per esercizio nella sessione attiva

Nella lista degli esercizi da eseguire ora a destra compare anche `~Nm` sotto ai set (`4 sets` / `~12m`), usando le stesse stime delle sezioni: `estimateExerciseSeconds()` divide i totali di gruppo già riconciliati — il singolo prende tutto il gruppo, i membri di un superset tengono il proprio tempo fisso configurato più una quota proporzionale ai set di forza (le quote sommano al totale di sezione). Senza storico utile (prima sessione di forza, slot skippato l'ultima volta) la riga mostra solo i set. Test aggiunti in `SectionTimeEstimateTest` (singoli, split superset, misto fisso+forza, skip/assenza storico); suite verde (JDK 21).

## Phase 203 — Polar: la scan resta viva a schermo spento dalla schermata di connessione

A schermo bloccato il Polar non si collegava finché non si sbloccava il telefono: Android sospende/throttla le scan BLE in background senza un foreground service, quindi la scan avviata da `HeartRateScreen` moriva con lo schermo e solo l'`ON_RESUME` successivo la riavviava (da cui l'health check che partiva subito dopo lo sblocco). Ora la schermata di connessione tiene un FGS scan-only (`PolarStreamingService.startScanning`, notifica "Searching for Polar…", stesso canale `IMPORTANCE_MIN`) finché è composta: `PolarManager.holdScanForeground()` all'ingresso, `releaseScanForeground()`/dispose all'uscita. Al `deviceConnected` il servizio passa al normale stato HR/connecting (`scanForegroundStarted` azzerato) e `stopScan()` non tocca il servizio, così la fermata della scan durante l'hand-off GATT non lo abbatte. Se il link è vivo o in riconnessione il rilascio non tocca il servizio. La scan globale da home/altre schermate resta invariata e best-effort a schermo spento, senza notifica permanente quando nessuno sta aspettando lo strap. Il beep e i 60s di readiness erano già globali in `PolarManager`: ora partono anche in questo percorso. `ServiceLinkState` esteso con `scanning`/`SCANNING` (priorità `reconnecting > scanning > standby > HR > connecting`) e test aggiornati; suite verde (JDK 21).

## Phase 202 — Stime sezioni: cardio fisso non gonfiato, forza stimata dai set

Tre correzioni alle stime `~Nm` accanto a WORKOUT/DAILY/WARMUP, partite dall'uso reale. (1) **Niente più 10 minuti di cardio diventati 20**: il surplus dell'envelope di sessione (`startedAt→completedAt` della sessione precedente) non viene più distribuito in proporzione a tutti i gruppi. Va **solo ai set di forza davvero eseguiti**, quindi un blocco cardio fisso resta 10 minuti anche se la sessione è durata un'ora; i gruppi solo-stretch/cardio non vengono mai gonfiati. (2) **La forza non vale più 0**: uno slot di forza eseguito ma senza finestra misurata (sessioni legacy precedenti ai timestamp per-slot, o schermata aperta dopo il primo set) parte da 3 min/set e viene calibrato sull'envelope della sessione, così la sezione DAILY non resta a ~4 minuti quando in realtà contiene 13-15 set. Gli slot **skippati** restano a 0, come prima. (3) **Tempo fisso come pavimento**: per stretch e cardio la stima non scende mai sotto il tempo totale configurato (hold × set, durata del blocco), anche se la finestra misurata era più corta; il resto del tempo misurato resta attribuito al lavoro. La stima resta **per routine** (sessione precedente della stessa routine, mai un'altra), quindi routine che condividono lo stesso warmup cardio o lo stesso blocco daily possono avere numeri diversi. Test aggiornati/aggiunti in `SectionTimeEstimateTest` (cardio fisso non gonfiato, floor stretch, forza legacy stimata dall'envelope, isolamento per routine); suite verde (JDK 21).

## Phase 201 — Polar globale, stella preferiti, tonnellaggio solo a reps intatte, niente micro-scroll

Quattro richieste dall'uso quotidiano. (1) **Polar da qualunque schermata**: il beep di inizio readiness ora parte nel `PolarManager` (singleton, funziona anche a schermo spento), non più solo se la pagina Heart è visibile; nuovo `GlobalPolarViewModel` con auto-scan all'avvio e a ogni `ON_RESUME` da `AppNavigation` (più dalla home dopo i permessi BLE) quando esiste uno strap noto e il link è giù; quando parte davvero la misura da 60s l'app naviga da sola alla pagina Heart. (2) **Preferiti ⭐**: nuovo flag `Exercise.isFavorite` (persistito come `favorite: true`, omesso quando falso), toggle stella nella scheda esercizio, `⭐ Nome` a sinistra nelle card di lista e nuova chip filtro `⭐` in AND con gli altri filtri. (3) **Tonnellaggio**: il ricalcolo reps al cambio peso vale solo se le reps non sono già state toccate/confermate (`repsTouched`) — altrimenti il peso cambia da solo; vale in singolo e superset. (4) **Micro-scroll**: le code `Spacer(32/80dp)` in forza/superset/stretch ridotte a `8dp` — forzavano overflow anche quando tutto stava in una pagina. Test: suite verde (JDK 21).

## Phase 200 — Reps ricalcolate restano grigie, skippati fuori da tutti i conti

Tre fix chiesti dall'uso quotidiano. (1) **Reps grigie al cambio peso**: il ricalcolo automatico a tonnellaggio costante (`tonnageAnchor` + `repsForSameTonnage`, singolo e superset) non marca più `repsModified` — le reps restano grigie come il pre-fill non toccato, solo il peso diventa viola; viola solo su tocco/conferma manuale delle reps. I flag `repsModified`/`weightModified` ora viaggiano nelle bozze process-death (formato esteso 6/10 campi, legacy 4/8 ancora accettate) così un restore non ridipinge di viola un ricalcolo automatico. (2) **Skippati esclusi ovunque**: `finalizeSession` (totale + `tonnageByBodypart`), i chart di `ActiveRoutineViewModel`/`SessionProgressViewModel` (tonnellaggio, e1RM, minuti stretch ora solo su set `done`) e `commonPreviousTonnage` filtrano `isUntouched()` — prima il pre-fill grigio persistito di uno slot skippato veniva contato come lavoro reale; ora la regola "lo skippato non rappresenta lavoro" vale in ogni lettore come già documentato in `CONVENTIONS.md`. (3) **Stime sezioni**: documentato in `SectionTimeEstimate.kt` che la sezione DAILY riflette già la lista filtrata per routine (i daily duplicati nella routine sono scartati in `init`, la stima li conta solo se presenti) e che gli slot skippati nella sessione precedente contribuiscono 0 (forza, nessun fallback) o durata configurata (stretch/cardio, "se lo fai dura X"), con ridistribuzione proporzionale del surplus di sessione invariata. Test: draft grigi post-ricalcolo (singolo + superset), skip/stima daily in `SectionTimeEstimateTest`; suite verde (JDK 21, 529 test).

## Phase 199 — Corpo libero: `[N]` reps per battere il PR

Solo corpo libero: dopo il badge tonnellaggio (e dopo `RM/T` unito) compare `[N]` — reps da fare all'ultima pesata per superare il tonnellaggio del record, es. `10 x 77 [11]`. Formula pura `repsToBeatTonnage()` (`floor(rec/self)+1`, testata); niente suffisso senza pesata, con PR senza peso corpo, o su manual/assisted. Suite verde (JDK 21).

## Phase 198 — PR uguali: un solo badge RM/T

Quando il set da miglior 1RM stimato e quello da miglior tonnellaggio coincidono (il caso più comune), singolo e superset mostrano un solo badge `RM/T` invece di due identici affiancati; se differiscono restano i due badge. Suite verde (JDK 21).

## Phase 197 — Description vuota: riga sottile senza bordo

La description vuota non è più un box bordato alto una riga intera: solo hint piccolo attenuato `+ Description`, centrato, senza bordo e con padding minimo — occupa circa metà spazio ma resta tappabile a tutta larghezza (un tap espande con focus immediato). Vale per singolo, superset e stretch. Suite verde (JDK 21).

## Phase 196 — START stretch largo come i riquadri Poliquin

Lo START/STOP del timer stretch usa la larghezza effettiva della riga dei 4 riquadri (`TempoBoxesRowWidth` = 4×52dp + gaps, 217dp) invece di tutto schermo o 0.85f — singolo e superset allineati ai quadrati. Suite verde (JDK 21).

## Phase 195 — Pulsante START stretch a tutta larghezza

Per coerenza grafica, lo START/STOP del timer stretch occupa la stessa larghezza dei riquadri Poliquin (`fillMaxWidth` invece di `0.85f`), sia nello stretch singolo che nel superset. Suite verde (JDK 21).

## Phase 194 — Superset come il singolo: PR affiancati, niente etichette

La pulizia grafica dei singoli (Phase 193: via scritta `Tempo X-X-X-X`, via header `reps | Kg`, rep-range centrato, niente spacer) è stata portata nel superset così le due schermate sono strutturalmente uguali: `TempoAnimation(showLabel = false)`, tolto anche il sottotitolo `Xs · loop N` sotto il countdown (come nello stretch singolo), via etichette `range | Kg/Assist.` sopra i picker con rep-range centrato sopra e soli picker sotto, tolto lo spacer prima di COMPLETE e fondo a 32dp. I PR tonnellaggio (T) e 1RM stimato (RM) ora stanno uno a fianco all'altro (`Row` con `weight(1f)`) invece che impilati, sia nel singolo che nel superset — ci stanno. Suite verde (JDK 21).

## Phase 193 — Tempi per sezione, reps a tonnellaggio costante, fix Pike 94m

Quattro ritocchi alla sessione attiva. (1) **Reps automatiche al cambio peso**: i picker di forza (singolo e superset) ora ancorano il tonnellaggio della serie (`reps × peso`, campo `tonnageAnchor` in UI) e a ogni passo di peso ricalcolano `repsForSameTonnage()` — sempre intere e sempre in eccesso (`ceil`): 50×10 che passa a 60 diventa 60×9 invece di 60×8. L'ancora si azzera su modifica manuale delle reps o conferma di reps/peso; bodyweight e assisted restano esclusi (per l'assisted il picker è l'assistenza, non il carico). (2) **Stime accanto a WORKOUT/DAILY/WARMUP**: ogni slot ora salva `startedAt`/`completedAt` (finestra reale della visita, parser round-trip, reset su switch/rientro nello skippato); `estimateSectionSeconds()` somma una durata per gruppo (i membri superset condividono la finestra e contano una volta) prendendola dalla sessione precedente e ripiegando su `timePerSetSeconds` per stretch/cardio. Se la somma delle finestre sottostima la sessione (schermata aperta dopo il primo set), il surplus rispetto a `startedAt→completedAt` dell'intera sessione viene distribuito in proporzione ai gruppi: le sezioni tornano così a sommare alla durata reale, mantenendo i pesi relativi. Se c'è una stima, anche una routine tutta-NORMAL mostra l'header WORKOUT. (3) **Tempo stretch completo**: il badge della riga stretch usa la finestra misurata (hold + recupero), mai meno della somma degli hold segnati done; nel superset resta la somma degli hold perché la finestra è condivisa dall'intera catena. (4) **Fix Pike 94m**: `GitgraphHistoryCalculator.cardioMinutesFor()` attiva il fallback ECG/envelope di sessione solo se almeno uno slot CARDIO è stato davvero eseguito; uno slot skippato (`completedEmpty`) non può più dipingere un giorno di stretch come 94m. Tolto anche il sottotitolo `Xs · loop N` sotto il timer stretch. Test: `TonnageMathTest`, `ExerciseTimingTest`, `SectionTimeEstimateTest`, `GitgraphHistoryCalculatorTest`, round-trip parser; suite verde (JDK 21).

## Phase 192 — Cambio batteria H10 solo manuale

Lo stato della pila CR2025 (data di installazione, ore attive, storico per la media) veniva resettato in due modi: in automatico da `BatteryLifeRepository.reduce` quando il livello riportato saliva di più di 5 punti rispetto alla lettura precedente, oppure a mano col tocco sulla % batteria nella schermata Heart Rate ("Did you replace the battery?"). Ora è **solo manuale**: tolti il rilevamento a salto e `JUMP_RESET_THRESHOLD_PCT`, e `reduce` si limita a creare la prima cella e ad aggiornare `lastLevel`/`lastReadingEpochSec`. Il rilevatore era comunque inaffidabile (la percentuale è un proxy di tensione piatto: non vedeva i cambi veri a ~100% e poteva scattare su una lettura rumorosa). `BatteryLifeReducerTest` aggiornato (una salita, anche grande, non resetta più la cella e non tocca lo storico); `CONVENTIONS.md` aggiornato.

## Phase 191 — Rientro negli esercizi skippati

Un esercizio chiuso come "skipped" (`completedEmpty`) non era più riapribile: il gate della riga era `!completed`, quindi il tocco non navigava. Ora `ActiveExerciseUi.isReopenable()` (`!completed || completedEmpty`) governa la riga singola e `any { isReopenable() }` il gruppo superset: la seconda visita riparte con touch tracking fresco (il bottone torna "SKIP", e al primo valore toccato di nuovo "COMPLETE"), e chiudendola con dati l'esercizio diventa performed. Il back-out ora **preserva i flag di completamento d'ingresso**: nuovo helper di modello `WorkoutSession.withExerciseSetsOnExit` per strength/stretch/cardio e `buildUpdatedSession(completed = false)` per il superset sostituiscono solo i `sets` — uno slot skippato rientrato e abbandonato resta skippato (solo un Complete esplicito lo sblocca). Nel Complete del superset un membro già performed all'ingresso resta performed anche se non toccato (`supersetMemberPerformed`), così richiudere una catena con un membro skippato non degrada gli altri. Test: `WorkoutSessionExitSaveTest`, `SupersetMemberPerformedTest`, `ActiveExerciseReopenableTest`; `CONVENTIONS.md` aggiornato. Suite verde (JDK 21).

## Phase 190 — Countdown stretch nel superset

Nel superset il timer dello stretch era un count-up (`elapsedSeconds` in `SupersetUiState`, azzerato a ogni START) mentre nello stretch singolo è un countdown a cicli; per di più il `StopwatchService` partiva senza `EXTRA_DURATION_SECONDS`, quindi notifica e vibrazioni restavano in modalità legacy. Ora `SupersetViewModel` è allineato a `StretchExerciseViewModel`: `countdownDuration`/`remainingSeconds`/`loopCount` nello stato, `StretchCountdown.start/tick` nel tick, durata = primo set STRETCH della catena (helper puro `supersetCountdownDuration`, fallback 60s), e la `SupersetScreen` mostra MM:SS con rosso negli ultimi 5s e sottotitolo `Xs · loop N`, passando la durata al servizio. Test: `SupersetCountdownTest`. Suite verde (JDK 21).

## Phase 189 — Switch esercizio anche sui daily

Gli esercizi della routine fixed-daily non erano sostituibili: le tre `switchEligible` di `StrengthExerciseViewModel`/`StretchExerciseViewModel`/`SupersetViewModel` escludevano esplicitamente gli slot daily, anche se `WorkoutExercise.isSwitchEligible()` e `withExerciseSwitched()` erano già compatibili (lo slot conserva `isDaily`/`excludeFromTonnage`). Tolto il vincolo — resta escluso solo il warmup (e il cardio, che non ha mai avuto l'icona di switch). `ActiveRoutineViewModel.applyExerciseSwitch` legge ora la baseline di ripiego dal contesto sidecar giusto per lo slot (`DAILY` per un daily, `NORMAL` altrimenti), come già fa `init`. Test: caso daily in `WorkoutSessionSwitchExerciseTest` (flag preservati e `slotContext = DAILY`); `CONVENTIONS.md#switch-exercise` aggiornato. Suite verde (JDK 21).

## Phase 188 — Vibrazioni stretch: fine ciclo sempre tripla

Nel cronometro a ciclo dello stretch la fine del ciclo non si sentiva sempre come tre vibrazioni brevi: il baseline `lastVibrationAt = -1` faceva partire il buzz "ogni 30s" a 29s/59s, e su uno stretch da 60s il buzz periodico da 2s (a 59s) si sovrapponeva alla tripla di fine ciclo. La logica è stata estratta da `StopwatchService` nell'oggetto puro `StopwatchBuzzSchedule` (enum `StopwatchBuzz`: `NONE`/`PERIODIC`/`LOOP_END`): baseline a **0** (primo buzz a 30s esatti, reset a 0 a ogni ripartenza del ciclo), la tripla vince sempre — sostituisce il buzz periodico nello stesso secondo e salta un buzz periodico che sarebbe ancora in corso a fine ciclo — e `vibrateTriple()` chiama `vibrator.cancel()` prima della forma d'onda. La modalità count-up (superset) usa `StopwatchBuzzSchedule.countUp`. Test: `StopwatchBuzzScheduleTest`. Suite verde (JDK 21).

## Phase 187 — Tooling Claude Code: hook a guardia dei dati, skill, multi-dispositivo

Il banner di backup in CLAUDE.md era solo un'istruzione: ora è imposto dall'harness. `.claude/settings.json` (tracciato) registra un hook `PreToolUse` su `Bash` che esegue `.claude/hooks/guard-device-data.sh` prima di ogni comando lanciato da Claude: se il comando può cancellare `gymdata/` o saltare il backup (`pm`/`cmd package` uninstall/clear, `adb uninstall`, `rm`/`mv`/`truncate` via `run-as`, test strumentati, baseline profile, macrobenchmark, `gradlew install…`, `adb install` a mano) restituisce `permissionDecision: "ask"`: il comando non parte mai in silenzio, serve la conferma dell'utente anche quando una regola di permesso lo approverebbe da sola. `scripts/install-debug.sh` non fa scattare nulla. Scelto "ask" e non "deny": la persona fa da cancello, quindi un'esecuzione legittima dopo il backup costa un clic; qualche falso allarme (`grep "pm clear"`) è un costo accettato. Nuove skill di progetto in `.claude/skills/`: `/install` (trova il telefono e lancia `install-debug.sh`), `/crash` (`pull-logs.sh` + diagnosi fino alla riga di codice), `/fase` (bump versione, CHANGELOG, test, commit `Phase N`). `install-debug.sh` e `pull-logs.sh` non indovinano più con più dispositivi collegati (telefono + emulatore, USB + Wi-Fi): elencano i device e chiedono `ANDROID_SERIAL`. `.claude/settings.local.json` (permessi personali) aggiunto a `.gitignore`. Dettagli in [CONVENTIONS.md#claude-code-data-guard-hook](CONVENTIONS.md#claude-code-data-guard-hook). Suite verde (JDK 21).

## Phase 186 — Crash report e traccia azioni salvati nell'app

Un crash di qualche giorno prima non era più recuperabile: Android aveva già ruotato via logcat, DropBox e `ApplicationExitInfo`. Ora l'app conserva i suoi in `gymdata/logs/`: `CrashReporter` installa un gestore delle eccezioni non catturate (prima di `super.onCreate()`, senza DI) che scrive `crashes/crash-*.txt` con stack trace, schermata corrente e la **traccia delle ultime azioni** (`Breadcrumbs`: navigazione con id reali, modifiche peso/reps unite per serie, complete/switch/uscita nei quattro VM esercizio, stato BLE, tutti gli eventi `AppLogger`). All'avvio legge lo storico `ApplicationExitInfo` (API 30+): ogni uscita è una riga in `app.log`, ANR (con thread dump), crash nativi, OOM e kill di sistema anche un report. `AppLogger` ha il livello `d`, scrive gli stack trace degli errori, conserva 90 giorni (come i crash report) con tetto di sicurezza a 5 MB (`LogRetention`, che tiene gli stack trace insieme alla loro riga); `PolarManager` ed `EcgRecorder` passano warning/errori da `Log` a `AppLogger`. Nuova schermata Options → Debug → **LOGS & CRASHES** per leggere e condividere i file (FileProvider limitato a `gymdata/logs/`). `scripts/pull-logs.sh` li copia sul PC (sola lettura sul telefono) per leggerli da qui. Solo locale, niente invio al server. Test: `BreadcrumbsTest`, `LogRetentionTest`, `CrashReportFormatTest`. Suite verde (JDK 21).

## Phase 185 — Stepper: fix overflow profilo, numero elastico, target 48dp

Revisione dei selettori −/+: i due `ScrollPickerInput` del profilo avevano `width(120.dp)` contro 152dp di contenuto (sbordavano 16dp per lato — tolto il vincolo, il wrap è esatto per costruzione); il numero ora ha `widthIn(min = 56.dp)` invece di 56dp fissi (valori lunghi come "102.5" allargano invece di finire sotto i pulsanti); `RoundStepButton` passato a target 48dp con cerchio visivo 32dp come `PickerButton` (singolo handler, haptic tick, niente doppi tap); KDoc del repeat corretta a 500ms. Suite verde (JDK 21).

## Phase 184 — Stepper `ScrollPickerInput`: − a sinistra, + a destra

La Phase 150 (TalkBack) aveva scambiato i due `PickerButton` nella `Row` — + a sinistra, − a destra — mentre tutti gli altri stepper (`RoundStepButton`) sono −/+ nell'ordine giusto. Rimesso − a sinistra e + a destra con le rispettive azioni/long-press al seguito. Suite verde (JDK 21).

## Phase 183 — Timer zone cardio più grandi e opachi

I timer M:SS nelle bande Z1..Z5 di `HrZoneTraceChart` (schermata cardio) erano piccoli (9sp) e semi-trasparenti: ora 13sp bold bianco 100% opaco su badge nero solido (nomi zone 12sp bold opachi). Ogni badge viene ristretto alla propria banda (scala il testo se la banda è bassa) e rientrato dal bordo destro per i readout lunghi H:MM:SS — non sborda mai nella zona vicina. Suite verde (JDK 21).

## Phase 182 — Pulsanti in maiuscolo con anti-overflow

Tutti i testi dei pulsanti (Button/OutlinedButton/TextButton/FAB, inclusi dialoghi) ora in CAPS: `ActionButtonText` fa `uppercase()` + `maxLines = 1` con ellissi (punto unico per i pulsanti primari), tutti gli altri `Text("...")` nei pulsanti resi maiuscoli con gli stessi tre parametri anti-sbordo. Le FilterChip restano escluse (selettori, non azioni). `CONVENTIONS.md` aggiornato. Suite verde (JDK 21).

## Phase 181 — Backlog scritto: `docs/BACKLOG.md`

Lista del lavoro noto-pendente (check device, merge restore, major dipendenze, split collector, ricorrenti) con motivi e punti di partenza, così le analisi future la trovano invece di riscoprirla. Linkata da `CLAUDE.md` e `README.md`. Suite verde (JDK 21).

## Phase 180 — Smoke release: self-test 10/10 su build R8

Release (`assembleRelease` + R8) firmata e installata sul telefono con backup verificato: Polar self-test **10/10 OK** su build minificata, nessun crash. Strada facendo: `verification-metadata.xml` esteso alle dipendenze di lint (falliva `lintVitalAnalyzeRelease`), sintassi `apksigner` corretta in `CONVENTIONS.md` (`pass:android`), pulsante "Test Polar" → "Polar self-test" (ambiguo). Suite verde (JDK 21).

## Phase 179 — Sprint 9 process-death: bozze set/timer/RPE

I set digitati (strength/superset/superset-stretch), i done degli stretch e la scelta RPE ora sopravvivono al kill: codec puri in `SavedStateHandle` + overlay all'init (previous/PR sempre da load fresco, mai dal draft; mismatch di taglia = draft ignorato). Timer in corso esclusi di proposito (un countdown ripartito da capo mentirebbe; il blocco cardio aperto resta chiuso dal disco come prima). RPE spostato nel VM. Nuovo `ExerciseSetDraftsTest` (9 test); suite verde (JDK 21).

## Phase 178 — Sprint 9 delete: rebuild sidecar fuori dal mutex

`delete()` e la coda di `runMaintenance()` ricostruivano i sidecar dentro il lock (full scan per esercizio, ~2.4s per 15) bloccando il save successivo. Ora `rebuildStatsSidecars`: snapshot mtime in lock, compute fuori, persist in lock con re-check (fallback a rebuild fresco se un save concorrente ha scritto nel mentre — stessa disciplina di `getExerciseStats`). Contratto invariato, pinnato da un nuovo test (delete della PR → sidecar dai sopravvissuti). Suite verde (JDK 21).

## Phase 177 — Regen baseline profile (SM-A556B, primo run col wrapper)

Profilo rigenerato dopo gli Sprint 1–8 (nuovi path: AtomicFiles, Channel, writer IO). Il wrapper ha funzionato end-to-end: backup verificato, uninstall, generate, reinstall, restore 534/534 + prefs — con un intoppo istruttivo nel mezzo (primo run ucciso dal timeout + harness senza `-r`), da cui la fix Phase 176. Nota: `startup-prof.txt` resta byte-identico al baseline (è l'output del generator con `includeInStartupProfile=true`, non un errore di commit) — ~2,4 MB ×2 nell'APK. Suite verde (JDK 21).

## Phase 176 — Script baseline: uninstall pulita prima del generate

Il primo run col wrapper è fallito con "Unable to find target package": l'harness installa SENZA `-r`, quindi qualunque `com.mygymapp` preesistente fa fallire il suo install in silenzio. Ora lo script disinstalla app + test-APK dopo il backup verificato (procedura storica già documentata). Trovato anche così: build non-debuggable a bordo = backup via `run-as` impossibile — reinstallare prima il debug con `install -r` (tiene i dati). Suite verde (JDK 21).

## Phase 175 — Decisione: niente layout adaptive

Registrata in `CONVENTIONS.md` (Non-goals): niente `WindowSizeClass`/two-pane senza decisione prodotto — degrado senza crash accettato. Suite verde (JDK 21).

## Phase 174 — Sprint 8 dipendenze: verification-metadata sha256

`gradle/verification-metadata.xml` (1012 artefatti): ogni futura build fallisce su artefatto manomesso/inatteso, JitPack/Polar incluso. Rigenerare con `--write-verification-metadata sha256` a ogni cambio dipendenze (workflow in `CONVENTIONS.md`). Risoluzione verificata verde; suite verde (JDK 21).

## Phase 173 — Sprint 8 throttle: sentinel con contenuto + fail-open

Il throttle di `runMaintenance` leggeva l'mtime (restore tar e salti d'orologio lo falsano; indietro = cleanup bloccato a lungo). Ora il sentinel tiene l'epoch millis nel contenuto (fallback mtime per i vecchi), e un timestamp futuro fa girare invece di bloccare. `shouldRunMaintenance` pura + test (`MaintenanceThrottleTest`, integrazione nel date-change test); `CONVENTIONS.md` aggiornato. Suite verde (JDK 21).

## Phase 172 — Sprint 8 restore: overwrite con stash in `_conflicts/`

Il restore sovrascriveva i file locali più nuovi in silenzio. Ora i byte locali vengono stivati prima in `gymdata/_conflicts/<timestamp>/` (best-effort, mai bloccante, dentro il tar, mai syncati) e il report conta gli "overwritten" a parte (`conflictBackupRelPath`/`buildRestoreSummary` puri). Niente merge UI — volutamente. Nuovo `RestoreSummaryTest`; `BACKUP.md §3.6/§5` aggiornati. Suite verde (JDK 21).

## Phase 171 — Sprint 8 dead-letter: anche gli altri 3 ledger

Stesso veleno dell'ECG (Phase 145) negli altri worker: file cancellato a mano = `markFailed` + retry ogni 4h per sempre. Ora `markDead()` (→ `EXPIRED`) in sessioni/readiness/pesate, `getPending()` ristretto a PENDING/FAILED ovunque, più `getAll()` simmetrico dove mancava. Nuovo `LedgerDeadLetterTest` (5 test); `SYNC.md §1.3` aggiornato. Suite verde (JDK 21).

## Phase 170 — Decisione: UI solo inglese, niente i18n

Registrata in `CONVENTIONS.md`: niente `strings.xml`, niente risorse per-locale, date in `Locale.US`/ISO. Tradurre i letterali è fatto (Phase 165); estrarre le risorse senza verifica overflow su schermo non è sicuro. Suite verde (JDK 21).

## Phase 169 — CI: action majors (checkout/setup-java v5)

La CI è verde al secondo run (test + debug + release su runner pulito). Chiudo i warning di deprecation con i major noti (`checkout@v5`, `setup-java@v5`). Suite verde locale (JDK 21).

## Phase 168 — CI fix: pacchetto `tools` obsoleto rimosso dal setup

Il primo run è fallito nello step SDK: `setup-android` installa di default anche il pacchetto `tools`, rimosso da Google anni fa (`Failed to find package 'tools'`). Ora `packages: platform-tools` + resto via `sdkmanager`. Suite verde locale (JDK 21).

## Phase 167 — Sprint 7 CI: GitHub Actions su push/PR

`.github/workflows/ci.yml`: JDK 21 pinnato, SDK via `setup-android`, `./gradlew test` + `assembleDebug` + `assembleRelease` unsigned. Niente device (baseline/emulator restano locali per scelta), così resta veloce ed ermetico; il free tier basta e avanza. `CONVENTIONS.md#local-test-gate` aggiornato (hook + CI). Da verificare al primo push (mai girata qui).

## Phase 166 — Sprint 7 beep: volume con preview al rilascio

Nuovo `BeepVolumeRepository` (prefs locali `sound`, mai syncate) + slider in Options: il drag persiste subito, il rilascio suona un beep a quel volume (`PolarManager.previewBeep`, senza vibrazione) così si sente ciò che si è scelto. `signalReadiness` legge il volume salvato (100 invariato di default). `BeepVolumeTest` (3 test sul coerce); suite verde (JDK 21).

## Phase 165 — Sprint 7 English-only: tutta la UI in inglese

Niente i18n multi-lingua per decisione: la UI mescolava EN/IT, ora è tutta inglese (pulsanti, dialog, stati sync, debug screen, contentDescription TalkBack, errori BLE/sync, date). Mesi/giorni da `Locale.US`/ISO (niente più dipendenza dalla lingua del telefono), numeri col `.` (i delta usano già `Locale.US`). Scelta deliberata: stringhe hardcodate, niente `strings.xml` — estrarre le risorse senza poter verificare overflow su schermo non è sicuro; code comment e docs storici restano misti (dev-facing). Test aggiornati (`PickerButtonDescriptionTest`); suite verde (JDK 21).

## Phase 164 — Sprint 6 igiene UI: colori in tema + micro-fix

Gli stessi 5 hex erano copiati in 12 file (verde/ambra/rosso/arancio andavano già alla deriva): ora `SignalGreen/Amber/Red/Orange`, `TrendBlue`, `GitgraphGreen` e `OnSkipped` in `Color.kt`, stessi valori, zero cambi visivi. Neutri canvas (White/Black) e hue locali dei grafici restano inline per scelta (documentato in `Color.kt`). Micro-fix: calcoli chart in `remember()`, `applicationContext` negli haptics, `rememberSaveable` nel preview, `Locale.US` nei delta. Verifica: build + suite verdi (niente harness UI nel repo).

Rimandato di proposito (serve device o decisione prodotto): i18n vera (l'app mescola EN/IT — estrarre `strings.xml` senza verificare overflow su schermo non è sicuro), layout adaptive, split dei collector caldi (senza misure è speculazione), pausa di `TempoAnimation` in background (manca `lifecycle-runtime-compose`).

## Phase 163 — Sprint 5 bilancia/beep: niente misure fantasma + release nativa

Impedenza ≤ 0 (contatto parziale) finiva in `500/0 = -Inf` clampato a 5.0% e salvato come misura vera: ora `calculate` ritorna null e `maybeSaveWeighIn` aspetta una lettura reale. `weightStable=true` hardcoded nei frame impedenza (semanticamente falso, per ora inerte) → false. Beep readiness: release immediata se `startTone` lancia (prima leak del player nativo); volume 100 volutamente invariato. `BodyCompositionCalculatorTest` +1, `VtrumpSenheProtocolTest` +1; suite verde (JDK 21).

## Phase 162 — Sprint 5 ECG: writer su IO + emit UI a 5 Hz

`writeSample` scriveva + flushava sul thread callback BLE (un flush su flash occupata ritardava anche l'HR): ora coda UNLIMITED con consumer su `Dispatchers.IO`, `stop()` chiude il canale e il writer svuota prima di chiudere. Emit waveform/snapshot da ~10 Hz a 5 Hz (stessa freschezza, metà churn; rimosso il contatore morto `samplesSinceLastEmit`). Nuovo `EcgRecorderTest` (header + N campioni + restart, con attesa deadline invece di sleep fissi); suite verde (JDK 21).

## Phase 161 — Sprint 5 HRR: delta su media 5s + soglie RR documentate

Il delta HRR usava il singolo campione istantaneo a +60s (un beat rumoroso spostava il risultato di vari BPM) e i delta fuori range sparivano senza conteggio: ora media mobile 5s da `hrSeries` (`hrrWindowAverage` pura) e ogni scarto incrementa `hrrDeltasDiscarded`. Le finestre RR diverse (readiness 300–2000, live 300–2500) sono intenzionali — non unificate, ma documentate in codice (HRV vs conteggio beat + flag PAUSE). `HrRecoveryMonotonicityTest` +3 test; suite verde (JDK 21).

## Phase 160 — Sprint 5 ECG live: percentuali oneste + gate coerenti

Tre bug estetici con effetto misleading: `regularPct` 100% a 0 beat (ora NaN → "—"), semaforo rosso con 3 beat per un singolo uneven (verdetto solo da 10 beat, prima pallino neutro), traccia zone congelata in NO_SIGNAL/STANDBY (gate su `linkStatus` come le altre card). Nuovo `LiveEcgSnapshotTest`; suite verde (JDK 21).

## Phase 159 — Sprint 5 readiness: timestamp con offset

`measuredAt` era `LocalDateTime` senza zona: un cambio fuso/DST spostava la misura sul giorno sbagliato (skip/rimisura errati, server senza ordinamento). Ora `OffsetDateTime`; lettori tolleranti (`measuredDateOf`/`measuredInstantOf`: nuovo formato, fallback legacy, mai throw) per data, media 7gg e ordinamento. `ReadinessRepositoryTest` +3 test; suite verde (JDK 21).

## Phase 158 — Sprint 5 passi: media su giorni-calendario

`DAYS.between` tronca (36h → 1 giorno): dopo un giorno saltato la "media giornaliera" era gonfiata fino a 2x. Ora divisore = giorni di calendario toccati in zona locale (`calendarDaysSpanned`, stessa mezzanotte di `previousDayTotal`). Nuovo `CalendarDaysSpannedTest` (6 test, incl. fuso). Suite verde (JDK 21).

## Phase 157 — Sprint 5 metriche: HRmax da un'unica fonte

Zone live (media Fox/Tanaka/Gulati) e TRIMP/gate/VO2max (solo Tanaka) divergevano di 2–4 BPM dal server, che usa la media. Ora `UserProfile.hrMax` delega a `HrZoneCalculator.estimatedMaxHr`: un'unica fonte per tutto. Nuovo `UserProfileHrMaxTest` (3 test); label Options e checklist aggiornate. Suite verde (JDK 21).

## Phase 156 — Sprint 4 release: keep HiltWorker + `assembleRelease` verde

I 5 `@HiltWorker` di sync oggi sopravvivono a R8 solo perché la `HiltWorkerFactory` generata li referenzia: un keep esplicito (`-keep @androidx.hilt.work.HiltWorker`) li blinda da qualunque path riflessivo futuro. Verifica: `assembleRelease` verde (R8 + manifest con extraction rules e cleartext). Suite verde (JDK 21).

Rimandato di proposito (serve device o decisione prodotto, non azzardato qui): `startup-prof.txt` byte-identico al baseline (rigenerare su device), major di dipendenze (Coil 3, OkHttp 5, security-crypto 1.1.x — la Keystore migration va testata sul telefono), CI/GitHub Actions (nel repo solo gate locale per scelta), `verification-metadata.xml` per JitPack/Polar.

## Phase 155 — Sprint 4 script: backup check veri + wrapper baseline-profile

Il check "tar non vuoto" di `install-debug.sh` passava sempre (il tar contiene la entry `gymdata/` anche senza dati): ora integrity via exit code di `tar -tf` + almeno 1 file vero (niente dir sole), `.sha256` sidecar, warning con 10s per Ctrl-C su crollo >50% vs backup precedente, hint anti-wipe su `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, `adb wait-for-device`, auto-`JAVA_HOME` JDK 21. Nuovo `scripts/generate-baseline-profile.sh` (backup verificato → generate → reinstall → restore gymdata+prefs con conteggio, prune a 5): il run manuale aveva già wipato dati reali una volta — `CONVENTIONS.md` ora manda allo script. Verifica: `bash -n` + suite verde (JDK 21), run su device rimandato al prossimo regen.

## Phase 154 — Sprint 4 rete/backup OS: cleartext coerente + extraction rules

Il preflight permetteva HTTP verso host privati (LAN/Tailscale) ma il manifest non dichiarava nulla: su API 28+ l'OS bloccava tutto il cleartext prima di OkHttp, quindi quel ramo era morto. Ora `usesCleartextTraffic="true"` esplicito (l'OS non sa esprimere range IP) con il rifiuto del cleartext pubblico lasciato al gate in codice (`SyncUrlValidator`, testato) — documentato in `SYNC.md §1.6`. In più `dataExtractionRules` exclude-all come controparte esplicita di `allowBackup=false` su API 31+. Verifica: build + suite verdi; `assembleRelease` nel Phase 156.

## Phase 153 — Sprint 4 JDK: toolchain 21 pinnata + hook auto-JDK

La build richiedeva JDK 21 ma niente lo diceva al tooling: default di macchina 25 = Gradle morto prima di compilare, e l'hook falliva il gate per motivi ambientali. Ora `kotlin { jvmToolchain(21) }` in `:app` e `:baseline-profile` (provisioning/detect automatico) e il pre-commit esporta `JAVA_HOME` su un JDK 21 locale se non impostato (rispetta un `JAVA_HOME` esplicito). Suite verde (JDK 21).

## Phase 152 — Sprint 4 versioning: bump 113→152 + gate sul max Phase

27 phase spedite senza bump (`versionCode` fermo a 113 mentre il CHANGELOG era a 140): versione in tar di backup, log, `appVersion` di sync e schermata Debug non identificavano più il codice. Ora 152/1.152 e `AppVersionTest` fallisce se `versionCode != max Phase` del CHANGELOG — il gate pre-commit lo impone d'ora in poi (codice, nome e changelog viaggiano insieme). Suite verde (JDK 21).

## Phase 151 — Sprint 3 process-death: bozze testi editor in SavedStateHandle

I testi digitati nei due editor (nome/bodypart/link/note esercizio, nome/giorno routine) vivevano solo in memoria: un kill di sistema li perdeva. Ora ogni keystroke è specchiato in `SavedStateHandle` e riapplicato sopra lo stato da repo all'init — al massimo si perdono stepper/numerici (step 2). Helper puri testati (`EditorDraftsTest`, 5 test: round-trip, overlay, all-null); suite verde (JDK 21).

## Phase 150 — Sprint 3 a11y: stepper usabili con TalkBack

Gli stepper +/− (`ScrollPickerInput`, il controllo più usato dell'app) erano `Box` da 32dp con solo `pointerInput`: invisibili a TalkBack e sotto il target minimo. Ora target 48dp (cerchio visivo invariato a 32dp), `role = Button` + action "Aumenta/Diminuisci ‹campo›" via semantics (niente `clickable()`: scatenerebbe un doppio `onClick` a ogni tap, il path touch resta su pointerInput), `fieldName` passato da tutti i 7 call site. Label pura e testata (`PickerButtonDescriptionTest`); semantics non copribile senza harness Compose (assente nel repo). Suite verde (JDK 21).

## Phase 149 — Sprint 3 UI: key stabili nelle Lazy list

Quattro `items()` senza `key=` dove l'ordine cambia (chip filtro chart, riscoperte BLE nelle due debug screen, autocomplete bodypart): lo stato delle righe poteva saltare di riga al riordino. Ora `key = { it }` / `deviceId` / `address` / `bodypart`. Suite verde (JDK 21).

## Phase 148 — Sprint 3 nav: result reattivi + coda switch

I result `savedStateHandle` erano letti con `get()` one-shot (se il set non triggerava un recompose, il `LaunchedEffect` non ripartiva e il result andava perso): ora tutti via `getStateFlow(...).collectAsState()`. E `switchedExerciseIds` era uno slot singolo (due switch consecutivi si sovrascrivevano): ora coda `"old,new;old,new"` accodata dai 3 producer e applicata in ordine (`appendSwitchResult`/`parseSwitchResults` puri in `AppNavigation.kt`). Nuovo `SwitchResultQueueTest` (4 test); suite verde (JDK 21).

## Phase 147 — Sprint 3 nav: eventi one-shot al posto dei flag booleani

`LaunchedEffect(flag)` con flag già `true` può rieseguire `onComplete/onBack` durante transizioni animate o pop lenti (doppia navigazione). Ora i trigger di navigazione sono `SharedFlow` senza replay consumati una sola volta (`completionEvent` nella base dei 4 exercise VM, `sessionRegisteredEvent` con id+data, `deletedEvent` nei due editor), mentre i booleani restano come stato durevole. Nuovo `CompletionEventTest` (esattamente-una-volta inclusa); suite verde (JDK 21).

## Phase 146 — Sprint 3 nav: la toolbar non bypassa più il prompt RPE

Il `BackHandler` era disabilitato durante il prompt RPE obbligatorio, ma il pulsante back della toolbar chiamava `abandonSession()+onBack()` incondizionatamente: un tap aggirava il prompt "non skippabile". Ora stessa guard anche lì (`if (!showRpePrompt)`). Suite verde (JDK 21).

## Phase 145 — Sprint 2 ECG: dead-letter al posto del retry infinito

`EcgSyncWorker` faceva `markFailed("not found")` + `retry()` per sempre (wakeup/radio ogni 4h) su un file che non tornerà mai — il ghost-sweep cancella l'`.ecg` senza toccare il ledger. Ora `markDead()` (→ `EXPIRED`, fuori da `getPending`) quando il raw manca, con reason che distingue sessione presente/assente (`WorkoutRepository.sessionFileExists`, scan per suffisso senza parse); il boot sweep marca morti gli id spazzati (`GhostSweepResult.deletedSessionIds`, loop in `MainViewModel`). Nuovo `EcgLedgerDeadTest` (4 test); suite verde (JDK 21).

## Phase 144 — Sprint 2 bilancia: peso convertito in kg da lb/jin/stone

`parseWeight` divideva il raw per `10^accuracy` e lo salvava così com'è, ignorando l'unità del frame: con la bilancia in lb il peso risultava sballato di 2.2x e l'errore si propagava a `UserProfile.weightKg` e alle kcal Keytel. Ora `DisplayUnit.toKg` converte (lb ×0.45359237, jin ×0.5, stone ×6.35029318), `displayUnit` resta per la UI. `VtrumpSenheProtocolTest` +4 test (lb/stone/jin/toKg); suite verde (JDK 21).

## Phase 143 — Sprint 2 ECG: header timestamp epoch, non nanoTime

`startEcgStreamingInternal` scriveva `System.nanoTime()` (monotonico da boot, senza epoch) nel campo header documentato come "ns since epoch": il server derivava offset insensati per ogni blocco cardio (`startTimestamp + sampleRate`). Ora `EcgRecorder.epochTimestampNs()` (`currentTimeMillis × 10⁶`, seam puro testabile). I file già registrati non sono correggibili — annotato per il server. Nuovo `EcgTimestampTest` (3 test); suite verde (JDK 21).

## Phase 142 — Sprint 2 FGS: background-safe + throttle notifica HR

`PolarStreamingService.start/updateHr/setReconnecting` ora ingoiano `BackgroundServiceStartNotAllowedException` come già facevano `stop/setStandby`, e `updateHr/setReconnecting` sono no-op a servizio spento (mai resurrezioni dopo `forceStop`). La notifica BPM passa per il puro `HrNotificationThrottle` (primo campione, poi solo su cambio E (≥5s OPPURE salto ≥5 BPM)): da ~3600 a ~700 intent/ora, e ogni intent in background era un potenziale restart-loop da 2s dentro `onNext` Rx. Nuovo `HrNotificationThrottleTest` (5 test); suite verde (JDK 21).

## Phase 141 — Sprint 1 integrità dati: scritture atomiche, ledger anti-amnesia, restore allowlist

Tutte le persistenza critiche (`Workout/Exercise/Routine/ScaleHistory/Readiness/UserProfile`, sidecar `_stats`/`_gitgraph`, `.idx`, checkpoint passi/batteria, log prune, restore) ora passano per `AtomicFiles` (tmp + fsync + rename) invece di `writeText` diretto: un kill a metà scrittura non lascia più YAML troncati persi in silenzio. I 5 ledger scrivono atomico e mettono in quarantena (`*.corrupt-*.bak`) gli YAML illeggibili invece di dimenticare ogni entry pending. `WorkoutRepository.save` con `date` cambiata sposta il file (cancellato l'orfano + indice ripulito, niente più doppi conteggi) e tutti gli ID 8hex sono minted con collision-check (`GymIds`). Lato rete: costruzione URL sempre dentro il `try` via `SyncUrlValidator` (URL errato = `Failure`, mai crash del worker) e restore filtrato da `RestorePathPolicy` (solo record-type noti, mai `_sync`/log/cache/sidecar). Nuovi test puri: `AtomicFilesTest`, `GymIdsTest`, `RestorePathPolicyTest`, `SyncUrlValidatorTest`, `WorkoutRepositoryDateChangeTest`, `LedgerCorruptionTest`; suite completa verde (JDK 21). Vedi `CONVENTIONS.md#atomic-file-writes`.

## Phase 140 — Polar: pulsante "ho cambiato batteria" sulla % batteria

Il salto automatico >5% non vede gli swap in cui vecchia e nuova cella riportano quasi la
stessa % (entrambe ~100%, voltaggio piatto). Ora la % batteria in `PolarDeviceBox`
(schermata HR) è tappabile e apre un dialog "Hai cambiato la batteria? Sì/No": il Sì
chiama `resetForNewBattery()` (stessa contabilità dello swap auto — ore uscenti credibili
≥2 h nella media, contatore a zero), senza chrome visivo extra. `BatteryLifeSpanTest` +3
test; `test` verde (JDK 21).

## Phase 139 — Polar: ore batteria sempre a 0, accumulo su tempo di connessione

Il contatore "ore attive" della CR2025 restava a 0 nonostante ore d'uso: accumulava il
wall-clock tra callback batteria consecutivi (cap 30 min), ma l'H10 ne spinge
essenzialmente una per connessione — ogni gap inter-sessione superava il cap e veniva
scartato, per sempre 0. Ora l'uso attivo è il tempo di connessione: `PolarManager` apre
un anchor su ogni `deviceConnected`, lo flusha su ogni disconnect (drop compreso: drop +
reconnect = due span, somma esatta) e lo checkpointa ogni 5 min (`BATTERY_HEARTBEAT_MS`,
così un process kill perde al max un heartbeat); singoli flush cappati a 15 min contro
clock jump. I callback batteria ora fanno solo seed + swap-detection (niente più doppio
conteggio), `MAX_SESSION_GAP_SEC` rimosso. Display a 1 decimale sotto le 10 h ("1.5 h"
invece di un fuorviante "0 h"). `BatteryLifeReducerTest` aggiornato alla nuova semantica
+ nuovo `BatteryLifeSpanTest` (4 test su `addActiveSeconds`); `test` verde (JDK 21).

## Phase 138 — Switch: badge confrontato col sostituito

Il badge tonnellaggio%/RM% di uno slot sostituito usava lo storico proprio del subentrato
(spesso assente → "primo dato", nessuna comparazione). Ora `applyExerciseSwitch` risolve il
riferimento con la pura `resolveSwitchBaseline`: prima lo storico dell'esercizio
*sostituito* (stesso bodypart+tipo per costruzione, pesi netti materializzati quindi
confrontabili), con fallback a quello proprio e infine a "primo dato" se mancano entrambi.
`ActiveRoutineBadgesTest` +4 test; `test` verde.

## Phase 137 — Switch+completa: la riga restava "da eseguire"

Completare un esercizio appena sostituito senza ripassare dalla lista lasciava la riga
"da eseguire" con "Sostituito: …" e senza tonnellaggio, pur coi numeri salvati su disco
(rientrava col pulsante grigio "Salta"). Causa: al pop finale arrivano insieme i due
`savedStateHandle`-result (`switchedExerciseIds` + `completedExerciseId`) e
`applyExerciseSwitch`/`markExerciseCompleted` giravano in concorrenza sulla stessa
`_uiState.exercises`, perdendo il completamento in un read-modify-write incrociato.
Ora un `completionMutex` li serializza, `applyExerciseSwitch` riporta il `completed` già
su disco costruendo la riga già col badge (via la condivisa
`ActiveExerciseUi.withCompletionFrom`, con le pure `tonnageChangePct`/`rmChangePct`), e
rivaluta `allCompleted`/`finalizeSession`. Nuovo `ActiveRoutineBadgesTest` (4 test);
`test` verde. Vedi `CONVENTIONS.md#switch-exercise` ("Switch + complete nella stessa
navigazione"). Nota per la sessione già colpita: i dati su disco sono intatti —
rientrare, toccare un valore e ricompletare rimette a posto la riga.

## Phase 136 — Polar: standby HR fuori da readiness/sessione

Fuori dai 60s di readiness e dalla sessione il Polar restava iscritto alle notifiche HR
(~1 Hz, radio sempre accesa per niente: l'ECG era già solo in sessione). Ora
`PolarManager` parcheggia lo stream in automatico — `enterHrStandby()` a fine readiness
(anche nei percorsi "già misurato oggi" / "pomeriggio, niente misura") e a fine sessione
(`stopHrSeriesCapture`), con riuscita automatica a inizio sessione/readiness
(`ensureHrStreaming`) — tenendo su il link BLE. Nuovo `PolarLinkStatus.STANDBY`
(prioritario su `receivingData`, mai confuso col ⚠️ `NO_SIGNAL`), notifica del foreground
service su "Standby · stream in pausa" (mai resuscitata dopo il `forceStop` di fine
sessione grazie al flag `isRunning`), e pulsante "Riattiva BPM live" nella schermata HR
(`resumeLiveHr()`; aprire la schermata non riuscita da sola, o lo standby non terrebbe).
Il reconnect con feature-ready resta in standby se idle, riparte se c'è sessione/readiness
in corso. Anche le due azioni debug nelle Opzioni (ECG-debug, self-test Polar) chiamano
`resumeLiveHr()` prima di raccogliere: senza, il self-test avrebbe collezionato zero
campioni e segnalato "fascia silenziosa" su una fascia sana ma parcheggiata.
`PolarLinkStatusTest` +2 test; `test` verde (343 test, JDK 21).

## Phase 135 — Stretch: countdown in loop con vibrazioni

Il timer degli stretch era un cronometro a salire scollegato dalla durata del set. Ora è
un countdown che parte dai `timeSeconds` del set e ricomincia da solo a zero: un buzz ogni
30s dentro il giro e tre vibrazioni veloci (waveform) a fine giro, con precedenza al
triplo quando coincidono (stretch da 30s = solo triplo). Il loop vive nello
`StopwatchService` (extra `EXTRA_DURATION_SECONDS`), quindi gira anche a schermo spento
con notifica che mostra il rimanente e il numero di giro; senza extra (superset) resta il
count-up legacy. Su schermo: `MM:SS` rimanente (rosso negli ultimi 5s) + riga
"60s · loop N", solo display — i set restano checkbox manuali. Matematica del loop nella
pura `StretchCountdown` con `StretchCountdownTest` (6 test); servizio invariato per il
resto. `compileDebugKotlin` + `testDebugUnitTest` verdi (JDK 21).

## Phase 134 — Pulsanti azione: più stretti, più grandi, più bold

I pulsanti azione occupavano tutta la larghezza dello schermo con il testo piccolo di
default. Ora i primari (Completa/Salta, Inizia/Termina, Start/Stop, Registra, Fatto +
Verifica backup/Invia/Ripristina nelle Opzioni) sono larghi l'85% e centrati, con
etichetta condivisa `ActionButtonText` (`CommonComposables.kt`: titleMedium a 18sp
ExtraBold). I pulsanti secondari/debug restano invariati. Solo UI, niente test nuovi;
`compileDebugKotlin` + `testDebugUnitTest` verdi (con `JAVA_HOME` su JDK 21: il JDK 25
di default fa fallire il build Gradle prima ancora di compilare).

## Phase 133 — Cardio: schermo acceso durante il blocco

`CardioExerciseScreen` teneva il timer visibile ma lo schermo andava in standby
a metà corsa. Ora imposta `view.keepScreenOn` solo mentre il blocco è in corso
(`isBlockRunning`, rilasciato in `onDispose`): niente permessi extra, niente
WakeLock, e fuori dal blocco il comportamento torna quello di sistema. Solo UI,
niente test nuovi; `compileDebugKotlin` verde.

## Phase 132 — Haptic tick: usage corretto + effetto predefinito

Il tick di Phase 131/131b restava silenzioso su alcuni telefoni pur girando senza eccezioni.
Diagnosi via `adb shell dumpsys vibrator_manager` (mostra per ogni vibrazione lo `usage` e se è
stata `ignored_for_settings` o `finished`): `vibrator.vibrate(effect)` senza attributi viene
classificato `usage: TOUCH`, e quel canale era `OFF` nelle `VibrationIntensities` del telefono
(Impostazioni → Vibrazione e aptica → Tocco) — il sistema scartava la vibrazione in silenzio,
a prescindere dal codice. Fix: `performHapticTick` passa ora `VibrationAttributes` con
`USAGE_HARDWARE_FEEDBACK` (canale separato, default MEDIUM, non legato al toggle "vibrazione al
tocco"; guard `SDK_INT >= R` per attrs, no-op prima). Il log confermava poi `finished` ma la
vibrazione restava comunque appena percettibile: il one-shot a ampiezza generica rende come un
ronzio debole sui motori lineari (riscontrato su Samsung). Sostituito con
`VibrationEffect.createPredefined(EFFECT_HEAVY_CLICK)` quando il device lo supporta
(`vibrator.areEffectsSupported(...)`, richiede `SDK_INT >= Q`; il device di test esponeva
`capabilities = [COMPOSE_EFFECTS, AMPLITUDE_CONTROL]`, `supportedEffects = [CLICK, DOUBLE_CLICK,
TICK, HEAVY_CLICK]`) — effetto tarato dal produttore sul motore reale, molto più netto a parità
di durata. Fallback al one-shot da 60 ms (`HAPTIC_TICK_MS`) se l'effetto predefinito non è
supportato. Nessun cambio di API esterna (`performHapticTick`/`rememberHapticTick` invariati).
Solo UI/haptics, niente test nuovi; `./gradlew test` + `assembleDebug` verdi.

## Phase 131 — Haptic feedback: tile home + step ± tenuti premuti

Piccola vibrazione (one-shot da 60 ms a ampiezza di default sul `Vibrator` di
sistema — `VIBRATE` era già nel manifest) alla pressione dei 4 tile della home
(`MainMenuTile`: il tick avvolge l'`onClick`) e a ogni attivazione dei `+/−` di
`ScrollPickerInput.PickerButton`: tap singolo e ogni scatto del long-press repeat
(+5 rip / +10 kg), letto via `rememberUpdatedState` così il blocco `pointerInput`
(keyed su `Unit`, mai riavviato) usa sempre la lambda corrente. Il tick vive
nell'helper condiviso `ui.components.HapticTick` (`performHapticTick` /
`rememberHapticTick`, try/catch perché l'haptic non deve mai rompere
l'interazione): il primo tentativo con `LocalHapticFeedback.LongPress` (~20 ms,
inoltre ignorato se il feedback aptico di sistema è spento) sul telefono non si
sentiva. Copre in un colpo solo tutti gli stepper esistenti (Strength, Superset,
RoutineEdit, Options). Solo UI, niente test nuovi; `./gradlew test` +
`assembleDebug` verdi.

## Phase 130 — Descrizione vuota collassata: via la freccia, label attenuata

La riga collassata di `CollapsibleDescriptionField` (descrizione vuota) non mostra più la
freccia `ExpandMore`: resta solo la label con `onSurfaceVariant` al 60% di opacità, così
l'attenuazione segnala che il campo è vuoto. Comportamento invariato (tap per
espandere con focus + tastiera, ricollasso da vuota). Solo UI, niente test nuovi;
`./gradlew test` + `assembleDebug` verdi.

## Phase 129 — Pulsanti: etichette più corte e tutte in bold

Rinominate (solo label visibili, nessun cambio di comportamento) tutte le etichette dei
pulsanti, tenendo le più brevi possibili senza perdere il significato: "Registra routine"→
"Registra", "Inizia/Termina cardio"→"Inizia"/"Termina", "Completa esercizio/superset"→
"Completa", "Segna come non eseguito"→"Salta", "Start/Stop Stopwatch"→"Start"/"Stop",
FAB "New Exercise"/"New Routine"→"New", "Add Exercise"→"Add", "Conferma"/"Ho capito"→"OK",
Options ("Verifica connessione"→"Verifica", "Verifica backup sul server"→"Verifica backup",
"Invia dati in coda"→"Invia", "Ripristina dal server"→"Ripristina", "Controlla passi ultime
24h"→"Passi 24h", "Debug ECG: registra e invia"→"ECG debug", "Self-test metriche Polar"→
"Test Polar", "Anteprima riepilogo fine routine"→"Anteprima riepilogo", "Disattiva avviso
powerlifting"→"Disattiva avviso", "Scale/Polar BLE Debug"→"Scale BLE"/"Polar BLE"), debug
Polar/bilancia ("Avvia/Ferma scan"→"Avvia"/"Ferma", "Dimentica …"→"Dimentica", "Genera pesate
di debug (65 giorni)"→"Pesate debug") e tile home "Heart & Scale"→"HR & Scale". Tutti i label
ora sono in **bold**: `labelLarge` del tema passa da `Medium` a `Bold` (copre in un colpo solo
`Button`/`OutlinedButton`/`TextButton`/`FilterChip`/FAB, che usano lo stile di default del
bottone) più `fontWeight = FontWeight.Bold` esplicito dove lo stile è custom
(`RoundStepButton`, `PickerButton`, tile della home). Titoli d'header, label di campo e
menu restano invariati. Commenti del codice e docs (CONVENTIONS/STORAGE/POLAR/SYNC/BACKUP/
testing-checklist/brief) allineati alle nuove label; le entry storiche del CHANGELOG sono
intoccate. Solo UI, niente test nuovi; `./gradlew test` + `assembleDebug` verdi.

## Phase 127 — Superset: nomi nel titolo in alto come gli esercizi normali

`SupersetScreen`: il titolo in `TopAppBar` ora mostra i nomi dei membri (`"Nome1 + Nome2 [+ Nome3]"`, ellipsis a una riga; `"Superset"` solo durante il load) come gli screen normali mostrano il singolo nome — rimossa la vecchia riga `"A + B"` nel corpo che duplicava i nomi in modo diverso. L'icona "switch exercise" per-membro si è spostata nella rispettiva `ExerciseInfoCard` (stessa eleggibilità di prima: solo membro intoccato), così nessuna funzione si perde. Resto invariato (info-card, set, PR). Solo UI, niente test nuovi; build verde.

## Phase 126 — Description collassata quando vuota (un tap per scrivere)

Nuovo `CollapsibleDescriptionField` (`ui/components`): quando la descrizione è vuota mostra solo una riga singola (`OutlinedCard` con label + freccia) invece del campo a 2–3 righe — resta visibile così si può aggiungere con un tap. Il tap espande e dà subito focus con tastiera aperta (nessun secondo tap per iniziare a scrivere); da espansa e ancora vuota si può ricollassare con la freccia in alto. Se il valore arriva dopo (load async) o non è vuoto, il campo è sempre esteso. Stesso debounce+flush dell'`AutoSaveTextField` originale (contratto di save invariato). Usato in `StrengthExerciseScreen`, `StretchExerciseScreen`, `SupersetScreen` (`ExerciseInfoCard`) + variante senza autosave (`CollapsibleNotesField`) per note in `ExerciseEditScreen`. Solo UI, niente test nuovi; build + `./gradlew test` verdi.

## Phase 125 — Tempo Poliquin nel superset: un loop per membro sotto HR

`SupersetScreen` mostra un `TempoAnimation` full-size per ogni membro FORZA con tempo abilitato, in stack sotto `HeartRateBar` (stessa posizione dello strength screen) con il nome del membro in `ForzaColor` sopra ogni loop così 2–3 tempi diversi restano distinguibili; niente quando nessun membro ne ha uno. Nessun cambio ViewModel — `SupersetMemberUi.exercise.tempo` era già caricato via `getById`. Solo UI, niente test nuovi; `./gradlew test` verde.

## Phase 124 — Contatore ore batteria Polar: colore di avviso

Il contatore "ore attive" nel `PolarDeviceBox` (schermata Heart Rate) ora cambia colore in base all'usura della pila corrente, indipendentemente dalla percentuale riportata (che resta piatta vicino al 100% per gran parte della vita della cella e da sola non è un segnale d'allarme utile, vedi Phase precedente su `BatteryLifeRepository`): giallo/ambra oltre 20h attive, rosso oltre 30h. Sfruttata l'occasione anche per ricostruire a mano lo storico di una pila mai rilevata come sostituita dal jump-detection automatico (il livello riportato è rimasto fisso al 100% dall'installazione della feature fino al cambio fisico di oggi, senza mai attraversare la soglia di rilevamento salto): stimate ~42h di connessione attiva dalle sessioni/readiness salvate dal 2026-08-27 a oggi, scritte a mano in `pastLifeSeconds` di `gymdata/_sync/battery_life.yml` così la nuova cella parte già con una media di riferimento.

## Phase 123 — Grafici bilancia/cardio: label asse X allineate ai puntini

I puntini dei grafici (`PointLineChart` in `ScaleTrendSection`/`CardioMetricsTrendSection`: peso settimanale, peso 2 mesi, resting HR, HRR 60s, VO2max) non erano centrati sulle label dell'asse X — le label vivevano in una `Row(SpaceBetween)` separata dal `Canvas` (item allineati ai bordi + padding orizzontale diverso dall'inset del canvas). Ora le label sono disegnate dentro il canvas stesso (`xLabels`, 11sp non-bold, `onSurfaceVariant`) sullo stesso `xFor(i)` dei puntini — allineamento garantito per costruzione; inset laterale portato a 28dp (prima 20px, tagliava le label dei valori ai bordi) e altezza grafici 90→110dp per ospitare l'asse. `./gradlew test` verde.

## Phase 122 — Badge PR senza date, via la riga "Ultima volta"

I badge `RMᴾᴿ`/`Tᴾᴿ` mostrano solo `reps × peso`, senza il suffisso `· GG/MM`, e la riga
`Ultima volta: … (· penultima: …)` sotto i badge è rimossa in strength e superset. Le date
(`prSessionDate`/`rmPrSessionDate`, `previousSessionDate`/`previousHistory*`) restano salvate
nel sidecar `history/_stats/` e popolate negli UI state — solo non renderizzate.

## Phase 121 — Picker di switch: tipo preselezionato, cambiabile, empty state dedicato

Nel picker "Switch exercise" il chip del tipo ora parte premuto (forza/stretch dello slot che
si sta sostituendo) ma resta tappabile: prima partiva deselezionato e toccarne un altro
filtrava sopra il filtro rigido finendo su lista vuota. Il `type` della route è solo la
preselezione (`selectedType` iniziale); restano hard filter solo bodypart + `excludeIds`, con
passthrough per il cardio (nessun bodypart significativo — così il chip Cardio mostra
qualcosa). La riga bodypart resta nascosta nel picker di switch (mostrerebbe un solo chip) e
l'empty state nomina bodypart/tipo bloccati (`No strength exercises for "Petto". Try another
type above.`, variante cardio che rimanda alla schermata Exercises dato che il picker non ha
il +) al posto del generico "tap + to create one".

## Phase 120 — Daily duplicato: il superset superstite resta superset

Quando un esercizio fixed-daily è anche nella routine avviata, la copia daily viene filtrata
dalla sezione DAILY (i dettagli per `exerciseId` non supportano duplicati). Il vecchio
`filterBreakingSupersetLinks` (Phase 85) azzerava sempre il link del predecessore, così togliere
il membro centrale di una catena da 3 (daily A→B→C con B anche nella routine) lasciava due
singoli nei daily invece del superset A→C da 2. Ora `filterStitchingSupersetLinks` (stesso file,
rinominato) ricuce: un superstite tiene il forward link se e solo se il superstite successivo
appartiene alla stessa catena originale (ogni flag in mezzo era `true`) — coda e confini di
catena restano azzerati, quindi nessun re-link tra vicini non correlati né coppie a cavallo di
sezione (`clearTailLink` invariato). Stessa regola per i riferimenti a esercizi cancellati.
Test rinominato in `FilterStitchingSupersetLinksTest` (11 casi: ricucitura centrale, testa, due
centrali, non-re-link oltre confine di catena); `./gradlew test` verde.

## Phase 119 — Tempo Poliquin: stepper in editor + loop animato in esecuzione

Ogni esercizio FORZA ha un `tempo` Poliquin (eccentrica-pausaBassa-concentrica-pausaAlto, es. `4-0-X-0`, ogni fase 0–5s o `X` = esplosivo): nuovo `Tempo`/`TempoDuration` in `data/model/Tempo.kt`, singola chiave `tempo` nel frontmatter (omessa se disabilitato `0-0-0-0`, come `isBodyweight`/`loadMode`; file legacy senza chiave = disabilitato). Editor: `TempoEditor` con 4 riquadri quadrati stile gitgraph (triangoloni larghi come il lato sopra/sotto, scala fissa X-0-…-5 senza wrap con triangoli disabilitati agli estremi, default nuovi `4-0-1-0`) nel blocco FORZA di `ExerciseEditScreen` via `onTempoStep`. Esecuzione: `TempoAnimation` sotto `HeartRateBar` in `StrengthExerciseScreen` (solo se abilitato) — loop infinito con fill dal basso verso l'alto in sequenza sulla durata reale (`X` = 0.35s), fasi a 0 sbiadite e skippate, token canvas-drawn con outline nero e icone vettoriali bianche con bordino nero uniforme; pause (stretch/picco) con icona pausa, eccentrica/concentrica con frecce giù/sù. Display superset per membro rimandato (dato già disponibile via `getById`). Test: `TempoTest` (8 casi: parsing X, validazione, disabled, activePhases, durate, stepper, round-trip) + 2 casi parser (round-trip X, omissione/legacy); `./gradlew test` verde.

## Phase 118 — Profilo in `gymdata`, backup `shared_prefs` negli script

Il profilo utente (anno nascita, altezza, sesso, peso) non vive più in `SharedPreferences` — un run baseline-profile (che disinstalla l'app) lo aveva appena wipato insieme a server URL + token. Ora è un file `gymdata/exercises/_settings.md` (source of truth, cache in-memory, `save()` suspend): finisce nel tar di `install-debug.sh` e nel backup full-store sul server come gli altri repo file. Sotto `exercises/` con prefisso `_` perché l'endpoint repo del server accetta solo path `exercises/`/`routines/` e già esclude i `_` dalla vista SQL — niente modifiche server, niente righe spurie nelle liste (skip simmetrico in `ExerciseRepository`). Migrazione una tantum dai vecchi prefs (poi cancellati); `birthYear` assente resta assente. `save()` suspend: adeguati i 4 chiamanti (3 in `OptionsViewModel` via `viewModelScope`, peso-bilancia dentro lo scope IO esistente). "Ripristina dal server" fa `refresh()` del profilo a fine restore (niente restart). Token/URL restano solo sul telefono in `EncryptedSharedPreferences`: mai sul server; rete locale di sicurezza via `install-debug.sh` (tar best-effort di `shared_prefs/` in `backups/prefs/`, mai bloccante) + nuovo `scripts/restore-prefs.sh` (con force-stop; dopo un full uninstall le chiavi Keystore sono perse e URL+token vanno reinseriti a mano — documentato). Test: `UserProfileParserTest` (4 casi); `./gradlew test` verde.

## Phase 117 — Switch finché "Segna come non eseguito"

La regola di eleggibilità dello switch segue ora il pulsante Complete: l'icona swap resta
visibile solo finché nessun valore è stato toccato nella visita corrente (il pulsante legge
ancora "Segna come non eseguito"; per-member nel superset, `done` per lo stretch) e si
nasconde appena si inizia a lavorare davvero — prima restava visibile anche dopo un tocco e
uno swap avrebbe scartato il lavoro in corso. Nella direzione opposta, uno slot bloccato su
disco da un tocco accidentale precedente resta recuperabile: `withExerciseSwitched()` accetta
`allowDiscardRecordedSets = true` (passato dai tre ViewModel solo a visita corrente
intoccata, su sessione ricaricata fresca — prima usavano la copia `currentSession`
potenzialmente stantia) e scarta il parziale precedente; slot completati e già-swappati
restano bloccati in ogni caso. Nuovi test (discard + lock retained); `./gradlew test` verde.

## Phase 116 — Ricordo vecchi set: storia N sessioni, skip filtrati, date sui badge

Il sidecar `history/_stats/{id}.yaml` passa a schema **v6**: ogni slot (contesto × approccio manuale/bodyweight/assistito) tiene le ultime 5 sessioni **eseguite** (`previousHistory*`, newest-first, con `date`/`sessionId`/`completedAt`/`tonnage`), `previousSessionId*` e `prSessionDate`/`rmPrSessionDate`; `previousSets`/`previousSessionDate` restano la testa per i lettori esistenti. Gli skip (`completedEmpty`) non avanzano più "ultima volta"/PR/storia (`performedSetsFor` filtra `isUntouched()` — prima il prefill trattenuto dallo skip spostava la data avanti). Ordinamento per `completedAt` pieno (stesso giorno in ordine orario), backdate conta per il PR ma non per la testa, re-save stessa sessione sostituisce la testa. Fix: `ActiveRoutineViewModel` usava ancora `if (isBodyweight)` invece di `previousSetsFor(loadMode)` — gli assistiti confrontavano contro il manuale — e il baseline on-demand dello switch camminava la storia a mano (ora legge il sidecar, come il resto). UI: badge `RMᴾᴿ`/`Tᴾᴿ` con giorno (`· 12/08`) e riga `Ultima volta: 28/08 · penultima: …` in strength e superset. Test: 8 casi Calculator (skip, cap 5, stesso giorno, backdate, re-save, date PR, merge==rebuild con skip) + 2 Parser (round-trip v6, vecchio YAML senza chiavi v6). `./gradlew test` verde.

## Phase 1 — Foundation
Android project bootstrap: Kotlin, Compose, Hilt, Material3 dark-only theme. Data models (`Exercise`, `Routine`, `WorkoutSession`, sealed `ExerciseSet`). Parsers (`MarkdownParser` + per-type parsers). Repositories with in-memory cache + `FileManager`. Navigation skeleton with all screens wired as placeholders.

## Phase 2 — Exercise management
`ExerciseListScreen` grouped by bodypart, FORZA/STRETCH color coding, picker mode. `ExerciseEditScreen` with auto-save, type toggle, bodypart autocomplete, default rep range (FORZA only). `BodyPartAutocomplete` and `ExerciseCard` components.

## Phase 3 — Routine management
`RoutineListScreen` with enable/disable toggle. `RoutineEditScreen` with day picker, per-exercise set/rep/time config, drag-and-drop reorder, round step buttons.

## Phase 4 — Active workout
`ActiveRoutineScreen` with completion state (strikethrough + checkmark), editable notes, progress section after all exercises complete. `StrengthExerciseScreen` with `ScrollPickerInput` and previous-session values. `StretchExerciseScreen` with stopwatch and set checkboxes. `AutoSaveTextField`. `StopwatchService` foreground with chronometer notification.

## Phase 5 — Progress & charts
`GitgraphView` (4×7 day grid) with per-cell tonnage % overlay and current-week routine names. `WeekViewScreen`. Per-session tonnage + per-bodypart tonnage stored in session frontmatter. Common-exercise comparison so routine changes don't distort gitgraph colors.

## Phase 6 — Media & polish
`StopwatchService` hardening: channel v2, `IMPORTANCE_DEFAULT` + silent sound, `FOREGROUND_SERVICE_IMMEDIATE`, dynamic-bitmap notification icon cycling through 5 colors, 30s vibration with drift-safe trigger logic. In-app `MM:SS` display with running-state dimming. `MainActivity` runtime `POST_NOTIFICATIONS` permission. `ImageCacheRepository` with SHA-256 keying and Google Drive URL rewrite.

## Phase 7 — Post-completion progress
`TonnageLineChart` pure-Canvas implementation. `ActiveRoutineScreen` progress section with filter chips (Totale + per bodypart), per-exercise tonnage change badge loaded from reloaded session. `WorkoutRepository.getSession()` + `getLastSessionForRoutine()` fixes.

## Phase 8 — Media display
`MediaPreview` component: Coil-backed images with Google Drive rewrite, YouTube thumbnail + Chrome Custom Tabs (after confirming WebView embeds are unworkable on Android). Live preview in `ExerciseEditScreen`. Permanent Coil disk cache at `filesDir/gymdata/image_cache/`.

## Phase 9 — History consistency & ID-based filenames
Typed ID prefixes (`ex-`, `rt-`). Session filename switched to `YYYY-MM-DD_{routineId}_{sessionId}.md` so routine lookups are a filename filter. `history/_idx/{exerciseId}.idx` exercise → session index maintained on every save/delete. Name sync on rename traverses the index instead of doing full scans. One-time migration rebuilds the index from scratch and renames old-format files. Auto-prune of sessions older than 3 months.

## Phase 10 — Code quality & bug fixes
ANR fix: `runBlocking` in `onCleared()` replaced with a dedicated `clearScope`. `DataChangedSignal` introduced. `slugify()` extracted to `data/util/StringUtils.kt`. Shared composables (`FullscreenLoading`, `EmptyStateBox`, `DeleteConfirmationDialog`, `RoundStepButton`) extracted. `WorkoutRepository.save()` deduplicates before writing the index. `ImageCacheRepository` streams downloads. Compose memoization added where it mattered. `DeleteConfirmationDialog` shared across edit screens.

## Phase 11 — Supersets
`RoutineExercise.supersetWithNext: Boolean`. Chain-link button in `RoutineEditScreen` pairs adjacent exercises; `SupersetPairContainer` drags as a unit via segment-based drag-drop (`ExerciseSegment` sealed class). `ActiveRoutineScreen` groups exercises into `Single` / `Superset` groups. `SupersetScreen` / `SupersetViewModel` with interleaved sets, pre-populated FORZA pickers, per-exercise tonnage badges, round-based set pairing. `material-icons-extended` dependency. Completion signal extended to `completedSupersetIds`.

## Phase 12 — Polar H10 integration
BLE subsystem under `data/polar/`: `PolarManager` facade, `EcgRecorder`, `EcgAnalyzer` (Pan-Tompkins + arrhythmia), `LiveEcgAnalyzer` (incremental), `UserProfile` repository. `PolarStreamingService` foreground service (`connectedDevice` type). `HeartRateScreen` with 60s HRV readiness (z-score vs 14-day baseline, `DELOAD/LIGHT/NORMAL/GOOD/PEAK`), VO2max (Uth), cardio-trend self-diagnosis card (`CardioTrendLoader`). `HeartRateBar` live HR + recovery semaphore in every exercise screen. `LiveEcgCard` live waveform + beat counter + PAC/pause/irregular/AFib flags. Automatic HRR detection, cardiac-drift regression, Keytel calories, Banister TRIMP. Session frontmatter extended with 14 cardio/ECG fields. `SessionProgressScreen` reachable from the gitgraph.

## Phase 13 — Data safety hardening
`AutoSaveTextField` flushes pending save in `DisposableEffect.onDispose`. `clearScope.cancel()` moved to `finally` inside `launch` in edit ViewModels. `StopwatchService.ACTION_START` made idempotent. `ImageCacheRepository` uses `HttpURLConnection` with 10s/15s timeouts. Polar `Disposable` lifecycle already disposed before reassignment (verified).

## Phase 14 — Performance pass
- `StopwatchService`: reuse a single `Bitmap`/`Paint`/`Canvas` across every notification tick instead of allocating 96×96 ARGB + Paint objects each second (~37 KB/s GC pressure eliminated during stretch workouts).
- `WorkoutRepository`: batch exercise-index writes via an in-memory `Map<exerciseId, Set<relPath>>` that is flushed once per save and once per migration pass. With N distinct exercises per session, drops 2N syscalls to 2 for the duration of the batch.
- `slugify()` and `ImageCacheRepository.convertToDirectUrl()`: top-level `private val` regex instances instead of constructing per call.
- `CardioTrendLoader`: single `partition { LocalDate.parse(...) }` replaces the two-pass filter, halving `LocalDate.parse` calls.
- `PolarManager.hrSeries`: `ArrayDeque` capped at 28 800 entries (~8 h @ 1 Hz) to bound memory under lifecycle bugs.
- `ExerciseRepository.getBodyparts()`: memoized result invalidated on `save()` / `delete()`.
- `ui/util/SupersetGrouping.kt`: shared `groupSupersets` helper consumed by `RoutineEditViewModel.buildExerciseSegments` and `ActiveRoutineScreen.buildExerciseGroups`.
- `ExerciseType.accentColor()` extension in `theme/Color.kt` replaces two inline `when` blocks in `ExerciseCard` and `ActiveRoutineScreen`.

## Phase 15 — VO2max HRrest baseline
- `PolarManager.finishReadinessMeasurement`: VO2max now divides by the minimum HRrest of the last 7 readings (stored as `hrrest_values` in `SharedPreferences("hrv_baseline")`, rolling window) instead of the single session's minimum HR. Falls back to today's value when the baseline has fewer readings. Removes most of the day-to-day noise (caffeine, sleep, stress) so the Uth output stabilises at ~±1–2 ml/kg/min session-over-session. HRmax still from Tanaka.

## Phase 16 — Session data hygiene
Audit of on-device `gymdata/` revealed 21/76 sessions were "ghost" shells (opened but never filled — `completedAt: ""`, all sets at 0), plus ~500 KB of orphan `.ecg` raw files from the same shells, plus YAML noise from full-precision floats and always-written zero ECG/HRV fields.

- **Ghost prevention** (`ActiveRoutineViewModel.onCleared`): when the user leaves the active routine without any completed exercise or any set with real data (`reps>0 ∨ weight>0 ∨ done=true`), the shell session file + its `.ecg` are deleted and the Polar stream is stopped. Uses the standard `clearScope` pattern.
- **Boot-time cleanup** (`WorkoutRepository.cleanupGhostSessions()` + `cleanupOrphanEcgFiles()`, wired in `MainViewModel.init`): one-shot scrub of pre-existing shells and of `.ecg` files whose `sessionId` has no matching `history/.../*.md`.
- **ECG-analysis preservation** (`ActiveRoutineViewModel.registerRoutine`): the raw `.ecg` is now deleted only when `ecgResult.hasAnything == true`. Failed analyses (file too short, <2 peaks, <5 valid RR) keep the file so it can be re-inspected. Added `PolarManager.ecgFileSize()` + structured logs in both `EcgAnalyzer` and the VM for post-mortem diagnosis.
- **Lifecycle fix**: `onCleared` always calls `stopEcgRecording()` + `stopHrSeriesCapture()` even for finalized-but-unregistered sessions, so the Polar stream no longer keeps writing indefinitely when the user backs out between `finalizeSession` and `registerRoutine`.
- **YAML compaction** (`WorkoutParser.toMarkdown`, `MarkdownParser.formatValue`): Double/Float values rounded to 2 decimals at serialization (`vo2max: 46.14` instead of `46.142857142857146`); ECG/HRV/recovery fields (`ecgBeats`, `sdnn`, `pnn50`, `poincareSd{1,2,Ratio}`, `afib*`, `restingHr`, `hrr60s`, `cardiacDriftBpmMin`, …) omitted from frontmatter when zero; `tonnageByBodypart` filtered to non-zero entries only.
- **Rep-range invariant** (`ExerciseEditViewModel` + `RoutineEditViewModel`): symmetric clamp — raising min above max pulls max up, lowering max below min pulls min down — so `min > max` can no longer be persisted. One-shot migration (`ExerciseRepository.fixInvalidRepRanges()` + `RoutineRepository.fixInvalidRepRanges()`, guarded by `.reprange_fixed` sentinel) repairs any existing `min > max` by setting `max = min`.

## Phase 17 — Fixed daily exercises + warmup distinction

Two related additions to routine/session modelling, both excluded from tonnage but fully counted by the (session-global) cardio metrics.

- **Fixed daily exercise container**: a reserved, non-deletable / non-disableable routine (`id: rt-fixeddaily`, `day: ""`) auto-seeded by `RoutineRepository.ensureFixedDailyRoutine()` inside `ensureLoaded()`. The user edits its exercise list like any routine; those exercises are injected at the start of every session. It's pinned to the top of the routine list, hidden from the week view (no day) and guarded against being started. See [CONVENTIONS.md](CONVENTIONS.md#fixed-daily-exercise-container).
- **Warmup vs normal per routine**: new `RoutineExercise.isWarmup` flag, persisted as the contiguous leading prefix of the exercise list. The routine editor renders a positional divider line (↑/↓ controls moving it by whole segments, snapped to boundaries so a superset never splits) above which exercises are warmup. The container's editor shows no line.
- **Tonnage exclusion**: new `WorkoutExercise.excludeFromTonnage`, resolved at session-build time (warmup + fixed-daily) and persisted per exercise. `ActiveRoutineViewModel` builds the session in `warmup → fixed-daily → normal` order (clearing superset links at each section boundary, and skipping a fixed-daily exercise already present in the routine since the detail flow keys by `exerciseId`). Every tonnage reader — `finalizeSession`, `SessionProgressViewModel`, `MainViewModel.computeCommonTonnage`, plus the per-exercise/historical comparisons — filters `!excludeFromTonnage`. New boolean fields are omitted from YAML when false, so existing files migrate as all-normal/all-counted.
- **Session UI**: `ActiveExerciseUi.category` (WARMUP/DAILY/NORMAL) drives section headers in `ActiveRoutineScreen` (`SessionSectionHeader`) — shown only when the session mixes categories. Excluded sections are muted, the WORKOUT header is highlighted; exercise cards are otherwise unchanged so the headers don't clash with the type-color borders or the superset frame.

## Phase 18 — Polar reconnection + notification UX

Diagnosed from a real session (2026-06-01, LEG): real tonnage but `sessionCalories: 14.88` — the H10 dropped early and never came back, freezing the cardio metrics. Root cause: `deviceDisconnected` tore everything down and stopped the foreground service without ever attempting to reconnect, and stopping the FGS removed the OS's permission to keep BLE alive in the background.

- **Auto-reconnect** (`PolarManager`): a `userInitiatedDisconnect` flag + `lastConnectedDeviceId` distinguish a manual disconnect from an unexpected drop. On an involuntary drop *during a session* the FGS is kept alive, a disconnect alert fires, and `scheduleReconnect()` retries `connectToDevice` every 10s until it returns. Outside a session the drop is a quiet stop. Reconnection is cancelled when the session ends.
- **Calorie/TRIMP reset moved to session start** (`startHrSeriesCapture`) instead of `deviceConnected`, so a mid-session reconnect no longer wipes the accumulated counters. Readiness measurement is skipped on a mid-session reconnect.
- **Notification UX** (`PolarStreamingService`): the ongoing FGS notification is downgraded to `IMPORTANCE_MIN` (no status-bar icon, collapsed, silent) on a new channel id `polar_hr_channel_min` (importance is immutable once a channel exists; the legacy channel is deleted). A separate high-importance `polar_hr_alert` channel fires a heads-up **pop-up with sound** only when the sensor disconnects mid-session, cleared on reconnect. Removing the FGS entirely was rejected — it's what keeps the connection alive when the screen locks between sets.

## Phase 19 — Polar notification + ECG reliability fixes

Two bugs found from a real session (2026-06-06):

- **Notification linger after H10 power-off** (`PolarManager`): when Bluetooth was disabled at the OS level, `blePowerStateChanged(false)` previously only logged the event. The foreground service notification remained visible until the BLE stack fully terminated. Fixed: `blePowerStateChanged(false)` now performs an immediate full teardown — stops the reconnect loop, disposes all streams, stops the foreground service, and resets connection state — mirroring a user-initiated disconnect. Additionally, `scheduleReconnect` now tracks `reconnectStartAtMs` and gives up after 5 minutes, calling `PolarStreamingService.stop()` and clearing `hrSeriesActive`. This bounds the scenario where the user leaves the app mid-session with the H10 off.

- **ECG watchdog blindspot** (`PolarManager`): the watchdog that restarts ECG streaming had a hidden condition `lastEcgSampleAtMs > 0` — it only fired once at least one ECG sample had been received. If `startEcgStreaming` was called but the H10 silently sent no data (SDK hang, PMD service not fully settled), the watchdog never triggered and ECG was stuck with a 20-byte header for the whole session. Fixed: added `ecgStreamStartedAt` timestamp, set at every `startEcgStreamingInternal` call. Watchdog now also triggers when `ecgStreamStartedAt > 0 && no sample in 15s`, logging a distinct "no first sample" message. `stopEcgRecording` resets both timestamps.

## Phase 20 — Persistent event log

`AppLogger` (`data/util/AppLogger.kt`), Hilt `@Singleton`, scrive in `filesDir/gymdata/logs/app.log` in aggiunta a logcat (non lo sostituisce). Formato: `2026-06-06 09:31:22 I Tag: messaggio`. All'avvio, pota le righe con data < oggi-10gg, poi appende.

Punti loggati:
- **PolarManager**: BLE power off, device connected/disconnected (con `involuntary` + `midSession`), ONLINE_STREAMING feature ready, ECG start request + streaming started + error + completed unexpectedly, ECG restart eseguito/saltato (con motivo), ECG watchdog trigger (con tipo: "no first sample" o "sample timeout"), HR streaming error, auto-reconnect attempt (con elapsed), reconnect timeout, readiness result (label + lnRMSSD + restingHr + vo2max + rrSamples).
- **ActiveRoutineViewModel**: sessione creata (id + routine + exercise count), ECG+HR capture started (con polar device id), ECG file size, analisi ECG (hasAnything + beats + durationSec + rmssd + pacs + pauses), sessione registrata (tonnage + kcal + trimp), sessione abbandonata, ghost session eliminata da `onCleared`, `onCleared` senza registrazione.
- **MainViewModel**: boot cleanup (ghosts + orphan ECG eliminati).

Lettura: `adb shell run-as com.mygymapp cat files/gymdata/logs/app.log`

## Phase 21 — Polar teardown on app swipe-away

`PolarStreamingService` ora è `@AndroidEntryPoint` e inietta `PolarManager`. Override di `onTaskRemoved`: quando l'utente rimuove l'app dai recenti, il foreground service sopravvivrebbe lasciando la notifica HR appesa e il Polar connesso. Ora forza `polarManager.disconnect()` (chiude gli stream, sgancia il link BLE, rimuove la notifica) e poi `stopForeground` + `stopSelf`. `android:stopWithTask` resta al default `false`, così `onTaskRemoved` viene effettivamente consegnato.

## Phase 22 — Schermata Opzioni + settimane powerlifting

Il FAB ingranaggio della Home non apre più direttamente il dialog "seed debug data": ora naviga a una nuova **`OptionsScreen`** (`ui/screen/options/`, route `Screen.Options`). La schermata ha due sezioni:

- **Dati di debugging**: testo esplicativo + pulsante che apre l'avviso di cancellazione e lancia `MainViewModel.seedDebugData()`. La logica seed resta in `MainViewModel` (condiviso via `hiltViewModel()`); il dialog è stato spostato qui da `MainScreen`.
- **Settimana powerlifting**: calendario mensile (frecce avanti/indietro, apre sul mese corrente evidenziando oggi) dove si seleziona una settimana — l'intera riga si illumina con il primary brand. Sotto, selettore "ogni X settimane".

Persistenza in `data/PowerliftingScheduleRepository.kt` (`@Singleton`, SharedPreferences `powerlifting_schedule`): salva il lunedì-ancora + intervallo. `isPowerliftingWeek(date)` calcola via `floorMod(weeksBetween(anchor, monday), interval)`. L'ancora è essa stessa powerlifting; intervallo 4 = 3 settimane normali + 1 powerlifting.

Effetti:
- **ActiveRoutineViewModel/Screen**: all'apertura di una sessione in una settimana powerlifting compare un overlay modale "SETTIMANA POWERLIFTING" sopra tutto (Box wrapper attorno allo Scaffold), con pulsante "Ho capito". Riappare a ogni apertura sessione.
- **GitgraphView**: nuovo parametro `powerliftingWeeks: List<Boolean>` (4 valori, uno per riga-settimana). Le settimane powerlifting hanno un bordo viola brand attorno all'intera riga (poco padding, non i singoli giorni). `MainViewModel` calcola i flag per le 4 righe del gitgraph.

## Phase 23 — Fix overlay powerlifting + progresso esercizi daily

- **Overlay powerlifting**: l'overlay "SETTIMANA POWERLIFTING" ora compare solo a sessione caricata (`!uiState.isLoading`). Prima `isPowerliftingWeek` veniva impostato all'inizio della init mentre `isLoading` era ancora true, così l'overlay lampeggiava e si chiudeva da solo appena la sessione finiva di caricare, prima che l'utente lo vedesse.
- **Esercizi daily — rep range e progresso**: gli esercizi fixed-daily non mostravano rep range né valori "precedenti". Nuovo campo `WorkoutExercise.isDaily` (serializzato in YAML, omesso se false). `ActiveRoutineViewModel` lo imposta quando `category == DAILY`. `StrengthExerciseViewModel` e `SupersetViewModel` ora: (1) leggono il rep range dalla routine `FIXED_DAILY_ROUTINE_ID` quando l'esercizio è daily, invece che dalla routine della sessione; (2) confrontano il progresso solo con sessioni passate in cui lo stesso esercizio aveva lo *stesso* stato daily — un es. daily contro precedenti sessioni daily, un es. normale contro precedenti sessioni normali, così lo stesso esercizio può cambiare ruolo tra i giorni senza contaminare le due storie. Il grafico di fine sessione era già escluso (filtra `!excludeFromTonnage`).

## Phase 24 — Preview "valori precedenti" più robusta

- **Preview per tipo, salta gli zeri, eredita l'ultimo set**: in `StrengthExerciseViewModel` e `SupersetViewModel` la scelta dei valori grigi "precedenti" aveva tre difetti. (1) Il confronto usava solo `isDaily`, quindi un warmup precedente veniva trattato come set normale; ora il tipo è la coppia `(isDaily, excludeFromTonnage)` → daily / warmup / normale, e la preview viene presa solo da sessioni dello stesso tipo. (2) Si fermava alla prima sessione dello stesso tipo anche se era tutta a 0-0 (es. un daily appena introdotto): ora cammina indietro tra le sessioni completate e prende la prima con almeno un set non-zero. (3) I set in più rispetto alla sessione precedente partivano da 0-0; ora ereditano l'ultimo set non-zero della preview (`lastMeaningfulPrev`). Vedi [CONVENTIONS.md](CONVENTIONS.md#previous-set-preview-match-type-skip-zeros-inherit-last-set).

## Phase 25 — Fix ECG analysis always failing + per-set preview inheritance

Diagnosed on the connected test phone with real data instead of guessing: `adb shell run-as com.mygymapp cat files/gymdata/logs/app.log` showed **every** registered session logging "ECG analysis: no result (file too short or exception)" going back to May, despite each `.ecg` file holding 1-2 hours of real, non-clamped signal (pulled via `adb shell run-as com.mygymapp cat files/gymdata/ecg/{id}.ecg` and replayed through the exact detector logic in Python).

- **Root cause**: `EcgAnalyzer.panTompkinsDetect`'s adaptive threshold was seeded from `integrated.max()` over the *entire* recording. A gym session reliably contains one motion artifact whose integrated value dwarfs any real QRS complex (measured ~18x the p99.99 percentile on a failing file vs ~2.7x on session that had succeeded); once that single sample set the global max, the threshold sat far above every real beat for the rest of the session, so `peaks.size < 2` and analysis returned `null` — every time. Fixed by switching to a threshold derived from a **trailing 5s local max** (`trailingMax`, O(n) monotonic deque) instead of the global one, so one artifact only blinds detection for a few seconds around itself. See [CONVENTIONS.md](CONVENTIONS.md#r-peak-threshold-must-be-local-not-global-max).
- **Root cause (unrelated second report)**: "previous set" preview stopping mid-exercise. `StrengthExerciseViewModel` gated the grey preview on one `hasProgress` flag computed over *all* sets of the exercise; filling in set 1 flipped it, and every other still-untouched set then showed 0-0 on next recompose instead of inheriting the previous session's value (reproduced on disk: a real "Copenhagen adduction" set dropped from 25kg to 1kg between two consecutive sessions with no such change actually made). `SupersetViewModel` already checked this per-set and never had the bug. `StrengthExerciseViewModel` now does the same. See [CONVENTIONS.md](CONVENTIONS.md#previous-set-preview-match-type-skip-zeros-inherit-last-set).

## Phase 26 — Untouched-exercise guard

Tapping "Complete Exercise"/"Complete Superset" without changing anything used to silently re-record last session's pre-filled numbers as this session's work, inflating tonnage and the per-exercise `%` change with a phantom identical set. Added real touch tracking (`repsTouched`/`weightTouched` on `StrengthSetUi`/`SupersetSetUi`, set only by explicit user actions — never by the prefill in `init`; stretch sets use their existing `done` toggle as the touch signal, since stretch has no prefill). If an exercise (or, for supersets, one side of it) is completed with nothing touched, it's saved as `completed = false, sets = emptyList()` — the same on-disk shape as an exercise the user never opened — so tonnage, `%` change, ghost-session detection, and next-session prefill all handle it correctly with no extra logic. `ActiveRoutineViewModel.markExerciseCompleted()` now checks the reloaded exercise's actual `completed` flag before ticking off the UI row, so an untouched exercise stays open and blocks session finalization like any other incomplete exercise. Added `WorkoutExercise.isUntouched()` and used it in `MainViewModel.computeCommonTonnage()` to exclude untouched exercises from the session-vs-session tonnage comparison behind the gitgraph's day color/`%` change — otherwise an untouched exercise counted as "0 tonnage" and silently dragged that day's average down. See [CONVENTIONS.md](CONVENTIONS.md#untouched-exercise-guard-completing-without-changing-anything).

## Phase 27 — Home button on session progress screen

`SessionProgressScreen` (the tonnage/kcal/TRIMP/ECG charts screen reached by tapping a gitgraph cell) only had the top-bar back arrow, which relies on the back stack popping to `Main`. Added an explicit Home icon button in the `TopAppBar` actions, wired in `AppNavigation` to `navController.navigate(Screen.Main.route) { popUpTo(Screen.Main.route) { inclusive = true } }` so it always lands on the home screen regardless of back-stack state.

## Phase 28 — PR badge on exercise screens

`SupersetScreen` shows a "PR NxM" badge (reps × heaviest weight ever logged for that exercise, same daily/warmup type, over the last 30 matching sessions) above each FORZA exercise's first set. Derived from the same per-session set history `SupersetViewModel` already fetches for the grey "previous value" prefill, reduced with `maxWithOrNull(compareBy(weight, reps))` instead of taking the most recent session.

`StrengthExerciseScreen` already had an all-time PR badge (`tonnagePr`, the single set with the highest reps×weight ever recorded, across full history, warmup excluded) shown above the media preview — kept that instead of adding the 30-session variant, and moved it down to sit between the "kg"/"rep" header row and the first set (matching where the phone-side change placed its own badge), so the two screens don't show two near-duplicate PR numbers in different definitions.

## Phase 29 — Simplify session progress screen, replace ECG text dump with charts

`SessionProgressScreen` was cluttered: a wall of ECG stat text, plus a tonnage chart with a filter-chip row (Totale / bodyparts / kcal / TRIMP / VO2max) that made it unclear what was being plotted. Reworked per user feedback:

- **Tonnage**: dropped the filter chips entirely — the chart now always shows total tonnage across recent sessions of this routine, no selection needed.
- **ECG**: replaced the paragraph of numbers with small per-metric trend line charts (reusing `TonnageLineChart`) — HR medio, HRR, VO2max, HRV (RMSSD + SDNN), Poincare ratio, HR a riposo, deriva cardiaca — each only rendered when it has recorded data, one point per past completed session (cross-routine, since these are physiological, not routine-specific). PAC/Pause/Irregular and AFib-screening counts stay as a single minimal text line, shown only when this session actually has anomalies.
- `SessionProgressViewModel` gained a small `ChartSeries(data, labels)` holder and a `cardioSeries()` reducer that drops zero/unset points so a metric a device didn't record doesn't render as a flat line at 0. No change to what gets saved to disk — this is display-only; `WorkoutSession` still persists every field it did before.
- The screen's root `Column` is now `verticalScroll`-able (it wasn't before), since the cardio section can add several chart cards.

## Phase 30 — Server sync (phone-side transport)

Added `data/sync/` — pushes raw session `.md` files to a self-hosted server over Tailscale
at the end of every session, for weekly analysis. Design lives in `docs/SYNC.md`; the core
decision it's built around is sending the session file's exact bytes unmodified, with all
interpretation on the server side, so the sync code never breaks when the on-disk YAML
schema changes (which happens most phases in this project). `SyncLedgerRepository`
maintains a local durable ledger (`gymdata/_sync/state.yml`, PENDING/SENT/FAILED per
session ID + content hash) so delivery survives app kills, offline phones, and a
temporarily-down server without losing anything — retried via `SyncWorker`
(`@HiltWorker`/`CoroutineWorker`, WorkManager) both as an expedited one-off right after
each session and a 4-hourly periodic durability net, both with exponential backoff.
`ActiveRoutineViewModel.registerRoutine()` enqueues right after the session's final save;
`WorkoutRepository`'s rename-sync paths requeue an already-SENT session if a later edit
changes its content hash. `OptionsScreen` gained a sync section: server URL + bearer token
fields, an enabled switch (off by default until both are filled in), a connection test
button, a pending-count/last-sync status line, and a "resync all" backfill action. New
deps: OkHttp (multipart POST), WorkManager + Hilt-Work (`MyGymApp` is now a
`Configuration.Provider`; WorkManager's default `androidx.startup` initializer is disabled
in the manifest so Hilt can construct the worker). The server side is a separate
repository (`MyGymApp_server`, spec at `docs/sync-ingestion/SPEC.md` there) — not part of
this codebase; not yet tested end-to-end against a live server from a phone.

## Phase 31 — `Exercise.isBodyweight`

Server-side analysis work (implementing the tonnage/PR/e1RM logic from `ANALYSIS_SPEC.md`
against synced session data) surfaced a real gap: `weight: 0.0` on a set is ambiguous
between "never touched" and "genuinely bodyweight work" (plank, push-ups — zero external
load by design), and any filter on `weight > 0` silently drops all bodyweight tonnage.
Added `isBodyweight: Boolean` to `Exercise` (toggled once per exercise in
`ExerciseEditScreen`, next to the rep-range picker, FORZA only), propagated onto each
`ExerciseSet.Strength` when a session's sets are built or re-saved
(`ActiveRoutineViewModel`, `StrengthExerciseViewModel`, `SupersetViewModel`) and persisted
per-set (`WorkoutParser`, omitted when false). Also fixed a related pre-existing bug in
`StrengthExerciseViewModel.updateSet()`: `allSetsFilled` required `weight > 0`
unconditionally, so it could never become true for a bodyweight exercise — now accepts
`reps > 0` alone when the exercise is marked bodyweight. `bestEstimated1RM`'s `weight > 0`
filter was deliberately left as-is: an Epley 1RM estimate is conceptually inapplicable
without external load, and evaluates to 0 for a bodyweight set regardless. See
`docs/SYNC.md`'s note on this change for why no sync-layer code needed touching — the
raw-file design absorbed the new field for free.

## Phase 32 — Session-RPE (Foster method)

Added subjective session-RPE collection at end-of-workout, driven by a server-side request
(the self-hosted server's tonnage-based ACWR monitoring needed a matching internal-load
signal to validate/enrich against — see `docs/SYNC.md`). `WorkoutSession` gained
`sessionRpe: Int?` (0-9, null only transiently before the prompt is answered),
`sessionLoad: Float?` (`sessionRpe × duration_minutes`, Foster's session-load method), and
`startedAt: String` (previously only documented in STORAGE.md, not actually on the Kotlin
model — now implemented and set at session creation, since `sessionLoad` needed a real
duration). `ActiveRoutineScreen`'s "Registra routine" button now opens a mandatory
`SessionRpeDialog` (two rows of 0-9 chips, no skip option, confirm disabled until a chip is
picked, outside-tap dismiss and the screen's back handler both disabled while it's open)
before the existing register flow runs; `ActiveRoutineViewModel.registerRoutine()` takes
the rating as a parameter rather than stashing it on `currentSession`, because the function
reloads the session from disk multiple times before its final save and an early write
would get silently overwritten — see CONVENTIONS.md's "Session-RPE prompt: apply after the
reload, not before" entry. Both fields are still nullable/omitted from the YAML when
absent (covers abandoned sessions and pre-existing history), following the same
omit-when-absent convention as every other optional session field, and sync automatically
via the existing raw-file transport with no sync-layer changes needed (`docs/SYNC.md`'s
second worked example of that design paying off). ACWR/readiness interpretation of this
data stays server-side, out of scope for this repo.

Note: the original server-side request explicitly asked for this to be optional/skippable;
made mandatory instead per direct follow-up instruction from the user, overriding that.

## Phase 33 — Polar battery warning at 70%

Added an early low-battery warning for the H10, triggered at 70% rather than the usual
20%. Prompted by a strap that stopped advertising entirely — invisible to every BLE scan,
so the app logged endless failed reconnects — while its CR2025 still measured 3.0V on a
multimeter and the last reported level had been above 50%. The cause is that a lithium
coin cell holds near-nominal open-circuit voltage until it is almost spent; what actually
kills it is internal resistance rising to the point where the ~10 mA transmit peak browns
out the radio mid-advertisement. The H10 derives its percentage from voltage alone (BLE
Battery Service 0x180F is a plain 0-100 integer, and there is no coulomb counter on the
device), so the reported number stays high and then falls off a cliff — it cannot express
the failure mode that matters. Hence `BATTERY_WARNING_THRESHOLD = 70`: below that the
number carries no predictive value and should be read as "replace it soon".
`PolarManager` gained a `batteryLow: StateFlow<Boolean>` alongside the existing
`batteryLevel`, cleared on disconnect and on BLE power-off; `batteryLevelReceived` now
also writes every reading to `app.log`, so the decay curve is recoverable across battery
cycles instead of only the instantaneous value being visible. `HeartRateScreen` tints the
existing battery row red and swaps in `BatteryAlert` below the threshold, plus an explicit
warning line. `HeartRateViewModel` collects the new flow separately rather than extending
its `combine`, which was already at the 9-flow overload.

Note: no reconnect-logic changes were kept from this investigation. An earlier attempt had
added a resident watchdog and an indefinite two-phase reconnect backoff on the theory that
`api.connectToDevice()` silently no-ops on a cold SDK cache; `adb` tracing showed the scan
was in fact reaching the BLE stack correctly and simply finding nothing, because the device
was not transmitting. Those changes were discarded — they also had the resident watchdog
sharing `reconnectHandler` with `scheduleReconnect()`, whose `removeCallbacksAndMessages`
cancelled the watchdog permanently after its first tick.

## Phase 34 — Raw ECG sync (fourth record type)

Added `EcgSyncLedgerRepository`/`EcgSyncApi`/`EcgSyncWorker` under `data/sync/`, following
the exact dedicated-classes pattern established for readiness and scale weigh-ins (see
Phase 30). Moves the goal of ECG analysis from "phone computes everything, raw waveform
discarded" toward "phone computes a lightweight local summary, server gets the raw
waveform for a heavier/more accurate analysis" — motivated by wanting more CPU budget and
potential ML/LLM-assisted interpretation than a phone can offer, informed by the user's
full history rather than one isolated session.

Structurally different from the other three sync pipelines because the source file
(`ecg/{sessionId}.ecg`) is ephemeral by design, not a permanent local record:
- The raw file is gzip-compressed before upload (`application/gzip`, longer OkHttp
  timeouts than the other three APIs) and `contentHash` is computed over the compressed
  bytes, verified against what the server actually receives.
- Deletion moved from `ActiveRoutineViewModel.registerRoutine()` (previously: immediate,
  once local analysis succeeded) into `EcgSyncWorker` (now: only after a confirmed `SENT`
  upload) — but only when sync is configured/enabled; otherwise the original immediate-
  delete-on-success behavior is unchanged, so phones without a server configured don't
  accumulate `.ecg` files with nothing to drain them.
- A new 30-day age cap (`EcgSyncLedgerRepository.expireStale()`) marks stale pending
  entries `EXPIRED` and deletes their file regardless of upload status — a deliberate
  departure from the other three pipelines' "retry forever" philosophy, needed because an
  ephemeral source file can't be allowed to accumulate unboundedly during an extended
  server outage (observed multi-day in practice — see Phase 30). `SyncStatus` gained this
  `EXPIRED` value; the other three ledgers never assign it.

`PolarManager.ecgFileFor()` added as a thin wrapper (mirrors `ecgFileSize`/
`deleteEcgFile`/`analyzeSessionEcg`). `OptionsViewModel`'s pending-count status line and
"Invia tutti i dati in coda" now cover all four pipelines — for ECG specifically, resync
only picks up files still present in `gymdata/ecg/`, since a file already uploaded and
deleted has nothing left on the phone to resend. `MyGymApp.onCreate()` schedules
`EcgSyncWorker.Scheduler.ensurePeriodic()` alongside the other three.

Server side (`MyGymApp_server`) not yet implemented — spec written
(`docs/sync-ingestion/ECG_SPEC.md`) covering `POST /v1/ecg`, the binary `.ecg` format, and
a new `ecg_recordings` SQLite table. See [SYNC.md](SYNC.md#fourth-record-type-raw-ecg) for
the full design, including why the server's raw store becomes the *only* copy of the
waveform once the phone deletes its local file (unlike sessions/readiness/scale, which all
keep the phone as a permanent secondary copy).

## Phase 35 — Drop local deep ECG analysis, keep only resting HR / VO2max

Following Phase 34's raw-ECG-upload feature, removed local execution of deep ECG analysis
entirely: `ActiveRoutineViewModel.registerRoutine()` no longer calls
`PolarManager.analyzeSessionEcg()`, so Pan-Tompkins QRS detection, RMSSD/SDNN/pNN50/
Poincaré, and arrhythmia markers (PAC/pause/irregular/AFib suspicion) never run on the
phone anymore. That analysis is now exclusively a server-side concern, run against the raw
waveform uploaded by Phase 34's sync pipeline. `EcgAnalyzer`/`PolarManager.analyzeSessionEcg()`
are left in the codebase unused rather than deleted — the raw file format they parse is
unchanged, and they cost nothing while dormant.

The phone keeps computing and showing only what doesn't require deep waveform analysis:
resting HR and VO2max (both derived from live HR/readiness tracking, shown at session end
and on the heart-rate/cardiovascular screen), plus TRIMP and kcal (Banister/Keytel,
computed continuously during the session, unchanged) and cardiac drift / HRR60s (cheap
HR-series computations, not deep waveform analysis — also unchanged).

Raw `.ecg` file handling simplified to send-then-delete with no local-analysis fallback:
if sync is configured, the file is unconditionally enqueued for upload (previously gated
on `ecgResult.hasAnything`) and deleted only after a confirmed server `SENT`; if sync isn't
configured, the file is now deleted immediately rather than conditionally kept for offline
inspection — there's no local analysis left that would ever consume it.

`WorkoutSession`'s 12 ECG-derived fields (`ecgBeats`, `ecgDurationSec`, `ecgAvgHr`,
`ecgSessionRmssd`, `ecgPacCount`, `ecgPauseCount`, `ecgIrregularBeats`, `sdnn`, `pnn50`,
`poincareSd1`, `poincareSd2`, `poincareRatio`, `afibSuspicionEpisodes`) are left declared
at their zero defaults rather than removed, for backward compatibility with sessions saved
before this change (the YAML parser and history views for old sessions keep working
unchanged). `SessionProgressScreen`/`SessionProgressViewModel` dropped the charts/text that
read those 12 fields (avg-HR-from-ECG, HRV RMSSD/SDNN, Poincaré ratio, PAC/pause/irregular
counts, AFib suspicion callout), keeping only HRR/VO2max/resting-HR/cardiac-drift charts.

Also deleted `CardioTrendLoader.kt`/`CardioTrendSection.kt` — a 4-week rolling cardio trend
view built on the same 12 ECG fields, discovered to be dead code (never called from any
screen, confirmed via repo-wide search) while auditing what needed to change. Removed
rather than updated, since nothing rendered it.

## Phase 36 — ECG debug send button

Added a manual "Registra e invia ECG di debug" button to Options' debug section, for
exercising the `POST /v1/ecg` round-trip (docs/SYNC.md "Fourth record type: raw ECG")
without running a full workout session: connect the Polar strap, open Options, press the
button. `OptionsViewModel.sendDebugEcg()` calls `PolarManager.startEcgRecording()` with a
synthetic id (`debug-{epoch millis}`, not a real 8-hex session id), waits 10 seconds,
stops, then enqueues the recorded file through the exact same
`EcgSyncLedgerRepository`/`EcgSyncWorker` pipeline a real session uses — no
debug-specific transport code. Requires a connected Polar device and a configured sync
server (same gating as "Invia tutti i dati in coda"); the button is disabled and an
inline result message explains why otherwise. `PolarManager.startEcgRecording()`/
`stopEcgRecording()` needed no changes — they were already generic (keyed only on the
connected device, not tied to an active `ActiveRoutineViewModel` session).

The `debug-` id prefix is a signal for the server team to tell debug uploads apart from
genuine session recordings if that ever matters (e.g. excluding them from real analysis
runs) — see the updated `ECG_SPEC.md` handoff note.

## Phase 37 — Options screen crash fix + redesign

Fixed a real crash: double-tapping "Invia tutti i dati in coda" fired
`OptionsViewModel.resyncAll()` twice concurrently; the second run's ECG file loop had no
`file.exists()` guard (unlike the other three record types' loops, which all had one) —
`EcgSyncWorker` deleting the file mid-flight after the first run's confirmed send crashed
the app with `FileNotFoundException` on `readBytes()`. Fixed with both a `file.exists()`
check (matching the other three loops) and an entry guard on `resyncAll()` itself so a
second tap while one run is in flight is a no-op instead of a second concurrent run.

Redesigned the Options screen debug/sync sections based on direct feedback that the
layout was cluttered:
- Removed "Inserisci dati di debugging" (seed data) entirely from the screen — the
  underlying `MainViewModel.seedDebugData()` is left in place, unused, in case it's
  wanted again later.
- Split the old single "Dati di debugging" card (seed button + Scale BLE Debug + ECG
  debug all mixed together) into two focused cards: "Debug bilancia" (just the Scale BLE
  Debug button) and "Debug ECG" (the record+send button from Phase 36).
- Reordered top-to-bottom: Powerlifting → Debug bilancia → Debug ECG → Sincronizzazione
  server — powerlifting first since it's the setting used most routinely, debug cards
  grouped together, sync last since it bundles the most controls.
- Pending-sync count changed from a single summed number to a per-type bullet list
  (Sessioni / Pesate / ECG) — `OptionsUiState` now exposes `syncSessionsPending`/
  `syncScalePending`/`syncEcgPending` alongside the existing summed `syncPendingCount`,
  all populated by the same `refreshSyncStatus()`.
- Added a 5s poll (`pollSyncStatusWhileScreenOpen()`) alongside the existing WorkManager-
  completion observer as a safety net — the observer only fires when a *specific* unique
  work name transitions to finished, which can miss a still-`ENQUEUED` job waiting on
  network constraints or the periodic durability net firing in the background. Reported as
  "doesn't seem to update well"; the poll is cheap (each ledger read is a small local YAML
  file) and guarantees the pending list is never silently stale for more than a few seconds.
- Unified button style: one filled `Button` per card for the primary/most-common action
  ("Invia dati in coda", the seed button previously), everything else (Verifica
  connessione, Test sincronizzazione, Scale BLE Debug, Registra e invia ECG, Disattiva
  avviso powerlifting) as `OutlinedButton` — previously inconsistent (e.g. "Test
  sincronizzazione" was filled, "Invia tutti i dati in coda" was outlined, with no
  discernible reason for the difference).
- Trimmed every description text to one short line; several were multi-sentence
  paragraphs restating what the button below already said.

## Phase 38 — ECG debug countdown + resync progress bar

Two follow-ups to Phase 37's redesign, from direct usage feedback:

- Moved the "Debug ECG" button from its own card into the sync card, directly below
  "Verifica connessione" — grouped with the other server-reachability checks instead of
  living in a separate card.
- The button now shows a live countdown while recording (`"Registrazione ECG… 7s"`,
  ticking down to 0) instead of a bare spinner — `OptionsViewModel.sendDebugEcg()` ticks
  `ecgDebugSecondsLeft` down once per second via a loop instead of a single 10s `delay()`.
- "Invia dati in coda" now shows a real determinate `LinearProgressIndicator` plus a
  percentage in the button label, instead of an indeterminate spinner. `resyncAll()`
  snapshots the total item count right after enqueueing (the denominator), then
  `trackResyncProgress()` polls all four ledgers' pending counts once a second and derives
  `syncResyncProgress` (0..1) from how much of that batch has drained, up to a 60s timeout
  (workers keep retrying via their own backoff after that regardless — the timeout only
  stops the UI from polling forever, it doesn't cancel the actual sync).

Also clarified, on request, the difference between "Verifica connessione" and "Test
sincronizzazione" (no code change, just for the record): the former is a bare `GET
/health` reachability check; the latter (`SyncDiagnostics.run()`) actually POSTs a real or
synthetic session and re-sends it to confirm the server's idempotency path answers
`duplicate` — a deeper functional test, not a duplicate control.

## Phase 39 — ECG analysis handoff doc for the server

No phone-side code changes. Wrote `docs/sync-ingestion/ECG_ANALYSIS_HANDOFF.md` in the
`MyGymApp_server` repo — a complete, formula-exact specification of the ECG analysis the
phone used to run (`EcgAnalyzer.kt`: Pan-Tompkins R-peak detection, RMSSD/SDNN/pNN50/
Poincaré, PAC/pause/irregular-beat/AFib-suspicion screening) before Phase 35 removed it
from the phone. Prompted by discovering, while inspecting the 39 real raw ECG files the
raw-sync backfill had sent to the server, that `ANALYSIS_SPEC.md` (server repo) still said
these 12 fields "arrive pre-computed... do not recompute them" — no longer true since
Phase 35, and left uncorrected until now, which would have misled anyone implementing
server-side analysis into thinking the fields already existed in synced data.

Corrected `ANALYSIS_SPEC.md`'s §"Already computed phone-side" and §6 accordingly (moved
the 12 ECG fields out of the "already computed" list, reframed §6 from "optional/skip
this" to "required — see handoff doc"). The handoff doc also explicitly separates what
was actually shipped and working (§1–§5, transcribed verbatim from source) from what the
original research doc (`docs/polar/implementation-guide.md`) sketched but never built
(PVC/QRS-morphology detection, RSA-via-FFT, DFA alpha1, per-exercise HRV baselines) — so
the server team doesn't assume a richer feature set exists than what's actually in
`EcgAnalyzer.kt`.

## Phase 40 — Gate automatic on-connect readiness measurement

The 60s resting-HR/HRV readiness measurement that auto-starts on first Polar connect now only
fires before 10:00 local time, and only if no readiness event has been persisted yet today
(`ReadinessRepository.getLatestForDate()`). Reconnecting the strap later the same day (e.g.
after an accidental disconnect) reuses today's already-saved result instead of re-measuring —
loaded back into `readinessResult`/`vo2max`/`restingHr` via `PolarManager.maybeStartAutoReadinessMeasurement()`.

## Phase 49 — Daily step average, piggybacked on readiness

Added a passive daily step count, read from the phone's own hardware `TYPE_STEP_COUNTER`
sensor (not the Polar strap) at the same moment the morning readiness test runs, since
that's the app's one guaranteed daily touchpoint and didn't justify a separate
trigger/service. New `data/steps/` package: `StepCounterReader` does a one-shot sensor
read (returns `null` on missing sensor/permission/timeout, never throws), and
`StepLedgerRepository` diffs it against a local-only checkpoint
(`gymdata/_sync/step_checkpoint.yml`, the counter is cumulative since last boot, not
"steps today") to produce an average-per-day figure that correctly spreads the total
across however many days were skipped since the last test, rather than reporting a
skipped multi-day total as if it were one day's steps. `ReadinessEvent` gained two
nullable fields, `stepsAvgPerDay`/`stepsDaysSpanned`, synced to the server through the
existing readiness pipeline (`ReadinessSyncApi`/`ReadinessSyncWorker`) untouched
otherwise — both fields ride the same envelope and file as the rest of the readiness
event. `ACTIVITY_RECOGNITION` (Android 10+ runtime permission) is requested
fire-and-forget when `HeartRateScreen` opens, alongside the existing BLE/scale permission
requests. Full field semantics and required server-side schema change:
[SYNC.md § Daily step average](SYNC.md#daily-step-average).

## Phase 50 — Steps: migrate from raw sensor to Health Connect, add debug button

Phase 41's `TYPE_STEP_COUNTER`-based implementation turned out not to work on real
hardware. Added an Options screen debug button ("Debug contapassi") to check the pipeline
without waiting for the next morning's readiness test, and it immediately surfaced the
problem: on this project's Samsung/One UI test device, `dumpsys sensorservice` showed the
sensor delivering only 1 event in 4 days despite `ACTIVITY_RECOGNITION` being granted.
Registering a persistent app-lifetime listener (`StepCounterManager`, started from
`MyGymApp.onCreate()`) didn't fix it either — `dumpsys` kept reporting `has sensor access:
false` for the app specifically, with every other app on the device reading `true`. Traced
to a separate OS-level "Health, fitness and wellness" permission, gating the same sensor,
that has **no manual toggle reachable from Settings** — Settings → Permission manager
showed it, but tapping into it offered no way to grant it. The only way to request that
permission is Health Connect's own flow.

Replaced the whole step-reading path with `HealthConnectStepsReader`
(`androidx.health.connect:connect-client`, new dependency — bumped `agp` from 8.7.3 to
8.9.3 in `libs.versions.toml` since connect-client 1.1.0 requires AGP 8.9.1+) and deleted
`StepCounterReader`/`StepCounterManager` entirely. `StepLedgerRepository` got simpler as a
result: Health Connect aggregates over an explicit time range itself
(`HealthConnectClient.aggregate`), so the checkpoint is now just "when was this last read"
(an `Instant`) instead of a raw counter value needing manual diff-and-handle-reboot logic.
The manifest permission changed from `android.permission.ACTIVITY_RECOGNITION` to
`android.permission.health.READ_STEPS`; `HeartRateScreen`'s fire-and-forget permission
request now uses `PermissionController.createRequestPermissionResultContract()` instead of
`ActivityResultContracts.RequestPermission()`. `ReadinessEvent`'s two nullable fields
(`stepsAvgPerDay`/`stepsDaysSpanned`) and the sync wire format are unchanged — this was a
read-path swap, not a schema change. Full details:
[SYNC.md § Daily step average](SYNC.md#daily-step-average).

The debug button stays in Options going forward: it's what actually caught this, well
before it would have otherwise surfaced (silently, as "steps always null") days later at
the next readiness test.

## Phase 51 — Centralize all runtime permission requests on the Home screen

BLE (Polar/scale) and Health Connect steps permissions were each requested from the
specific screen that needed them (`HeartRateScreen`). Moved to a single `LaunchedEffect` in
`MainScreen` (`RequestAllRuntimePermissions`, backed by a new small `PermissionsViewModel`)
that fires every time Home appears — so a permission the user revokes later, or one that
was never granted because they simply never navigated to the screen that asks for it, gets
re-prompted from the one screen every session always passes through, not silently left
missing. Both requests stay fire-and-forget with no-op callbacks: BLE scanning and the
Health Connect steps read both already check their own permission state lazily wherever
they're actually used (`HeartRateScreen`'s scan buttons, `PolarManager`'s readiness flow),
so Home's job is only to prompt, never to gate an action on the result. `POST_NOTIFICATIONS`
stays where it was (`MainActivity.onCreate()`, before Compose even starts) — moving it
wouldn't have changed behavior, only where it lives.

## Phase 52 — Fix Health Connect permission dialog not appearing at all

Phase 42/43's Health Connect integration compiled and ran, but the permission dialog
itself never showed up: `PermissionsActivity` (Health Connect's own) opened and
self-closed within ~30ms, with no dialog, no error, and no logcat trace explaining why —
confirmed via `dumpsys activity activities` showing the activity transition completing and
immediately reversing. Root cause: Health Connect requires the requesting app to declare a
"permissions rationale" activity — its explanation of what the app does with health data —
and refuses to show the permission dialog at all if that declaration is missing or
incomplete, rather than failing loudly. Two separate manifest declarations are required,
one per Android version range (confirmed against Android's own Health Connect
documentation): an `<activity>` with an `androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE`
intent-filter for Android 13 and below, AND an `<activity-alias name="ViewPermissionUsageActivity">`
(with `android:permission="android.permission.health.START_VIEW_PERMISSION_USAGE"` and a
`VIEW_PERMISSION_USAGE`/`HEALTH_PERMISSIONS` intent-filter) for Android 14+ — the test
device is Android 16, so only the alias was actually exercised, but both are needed for
real device coverage. Phase 42 had added only a same-intent-filter-on-MainActivity
half-measure, which doesn't satisfy either requirement.

Added `PermissionsRationaleActivity` — a real Compose screen explaining what steps data is
read, when, and where it goes (self-hosted sync only, opt-in) — and wired both manifest
declarations to it. Confirmed fixed on hardware: `dumpsys activity activities` now shows
Health Connect's `PermissionsActivity` staying resumed (dialog visible) instead of
self-closing, and after granting, `dumpsys package` shows
`android.permission.health.READ_STEPS: granted=true`. The Options debug button (Phase 41)
confirmed the full path end to end afterward.

## Phase 53 — Steps: show a real number on the very first read, not just from day two

After Phase 44 fixed the permission dialog, granting it still showed nothing — expected
given the checkpoint-diff design (first-ever read has no "previous" checkpoint to diff
against), but a needlessly bad first impression: Health Connect already has historical step
data from before the app ever had permission to read it, so there was no real reason to
wait a full day for the first number. `StepLedgerRepository.recordReadingAndComputeAverage()`
and `.peek()` both now fall back to querying the last 24h directly (a real Health Connect
time-range query, not a diff) when no checkpoint exists yet, reporting `daysSpanned=1` for
that reading same as any single-day reading. Every subsequent read goes back to normal
checkpoint-diffing. No schema/wire-format change.

## Phase 54 — Show step count on the readiness card

The synced `stepsAvgPerDay`/`stepsDaysSpanned` had no on-screen representation anywhere —
the only way to see them was the Options debug button or reading the raw `.md` file. Added
them to `PolarManager.ReadinessResult` (previously only carried HRV/resting-HR/VO2max) and
to the readiness card in `HeartRateScreen`, next to VO2max. Since the Health Connect steps
query is async and slightly slower than the rest of readiness (see
`finishReadinessMeasurement()`), the steps fields patch onto the already-published
`_readinessResult` a moment later rather than holding up the HRV UI update for them — guarded
by a `readiness` value match so a slow steps read can't clobber a newer measurement if the
user re-tests within the same session. Absent (not `0`) until that patch lands, and stays
absent if there's no prior checkpoint. Lets the user confirm on their own device, right on
the readiness screen, that a real number shows up the morning after granting the Health
Connect permission — the thing Phase 44/45 fixed.

## Phase 55 — Show steps walked during the session, display-only

Session-end summary (`SessionProgressScreen`, the kcal/TRIMP/VO2max card) now also shows
steps walked during that specific session's own `startedAt..completedAt` window — queried
fresh from Health Connect (`HealthConnectStepsReader.totalSteps`) each time the screen
loads. Deliberately **not** saved onto `WorkoutSession` or synced anywhere: the figure that
does get persisted/synced is `stepsAvgPerDay` on the readiness event, a whole-day average,
a different number measuring a different thing. This is purely informational for the user
in the moment, nothing server-side needs or expects it. Null (not shown) when Health
Connect is unavailable or the session predates `startedAt` being recorded.

## Phase 41 — Live HR-zone widget

Added a live, on-device %HRR (Karvonen) Z1-Z5 zone widget to `HeartRateBar`, following the
spec drafted server-side (see [SYNC.md](SYNC.md)) alongside the sync server's retrospective
`compute_hr_zone_minutes`. `HrZoneCalculator` mirrors the server's zone math exactly: `max_hr`
is the unweighted mean of the Fox/Tanaka/Gulati age formulas (from `UserProfile.birthYear`,
newly added to the profile — falls back to the existing `age` field for users who haven't set
one), `resting_hr` comes from today's readiness measurement or a 7-day trailing average
(`ReadinessRepository.getRecentAverageRestingHr()`, new), falling back to plain %HRmax if
neither is available. `HrZoneTracker` accumulates per-zone minutes in memory for the
in-progress session only (reset on `startHrSeriesCapture()`) — not persisted; the server-side
ECG-derived analysis after sync remains the durable historical record. `HeartRateBar` gained a
zone chip ("Z3 · 74%") and a thin time-in-zone stacked bar, using the same zone color palette
as the server dashboard for visual consistency. Entirely local-first: no server reachability
required at workout time.

## Phase 42 — Cardio blocks: a third exercise type with explicit start/stop

Added `ExerciseType.CARDIO` alongside FORZA/STRETCH, so a session can mark exactly when a
cardio phase begins and ends instead of only having a session-wide, undifferentiated HR
stream. Cardio exercises (e.g. "Corsa leggera", "Bici") are catalog entries like any other,
created via the normal exercise editor (new third `FilterChip`). In a routine, they have no
pre-configured set count — `RoutineEditScreen` hides the Sets/rep-range/time-per-set fields
for CARDIO and, since a cardio exercise's data doesn't fit the reps/weight-or-timeSeconds/
done shape `SupersetViewModel`/`SupersetScreen` know how to interleave, the "Superset" link
button never shows next to one either (guarded with an explicit `error()` in both files'
exhaustive `when` branches as defense-in-depth, on top of the upstream UI prevention).

New `CardioExerciseScreen`/`CardioExerciseViewModel` (mirroring
`StretchExerciseScreen`/`ViewModel`'s completionSaved/onCleared pattern) show "Inizia
cardio"/"Termina cardio": each press cycle appends one `ExerciseSet.Cardio` block
(`startedAt`/`endedAt`/`avgHr`/`maxHr`) to the exercise's `sets` — several blocks are
supported per session (e.g. 10 min bike then 20 min run, or cardio resumed later after
stretching in between). `avgHr`/`maxHr` are computed on-device from `PolarManager.heartRate`
while a block runs, accumulated in the ViewModel (not `PolarManager` — a block is a session/
exercise concept, not a Polar-subsystem one). A block still running when the app dies
mid-session (not a clean "Termina cardio") is closed silently next time the screen opens,
same spirit as the existing ghost-session guard, which itself was extended to treat a
started-but-unfinished cardio block as real data (same treatment as a touched strength/
stretch set). `excludeFromTonnage` is always `true` for CARDIO. The screen also shows a
small history panel for the same `exerciseId` across past sessions, reusing
`WorkoutRepository.getSessionsForExercise()` unchanged and aggregating inline (summed
duration, averaged `avgHr`, maxed `maxHr`) — no new repository.

**No change to the raw ECG pipeline.** `EcgRecorder`/`startEcgRecording`/`stopEcgRecording`
and the binary `.ecg` format are untouched — still one continuous stream per session. Instead,
the sync server (documentation only here; implementation is `MyGymApp_server`'s job) derives
per-block sample ranges after the fact by combining each block's absolute `startedAt`/
`endedAt` (from the synced session YAML) with the `.ecg` file's own `startTimestamp`+
`sampleRate` header (from the separately-synced raw ECG) for the same `sessionId` — see
SYNC.md's new "Cardio blocks" section. Absolute timestamps were chosen over a phone-computed
sample offset specifically to avoid compounding sample-rate drift over a long recording.

## Phase 43 — Cardio UX fixes: dedicated section, configured-duration countdown, no bodypart

Three fixes to Phase 42's cardio exercises, from real on-device usage feedback:

1. **Dedicated "Cardio" list section instead of bodypart grouping.** Cardio exercises have
   no meaningful bodypart, so they used to land in a stray/blank `groupBy` bucket mixed in
   wherever iteration order happened to place it — easy to miss unless searching by exact
   name. `ExerciseListViewModel` now partitions CARDIO exercises into their own
   `cardioExercises` list, always rendered by `ExerciseListScreen` as a fixed "Cardio"
   section pinned above the bodypart groups (applies to both the plain list and the
   routine-editor picker, since they share the same screen/VM). The `BodyPartAutocomplete`
   field is now hidden entirely in `ExerciseEditScreen` for CARDIO, and `bodypart` is forced
   to `""` on save (`ExerciseEditViewModel`) rather than left showing an unused field.
2. **Configured-duration countdown, not a count-up stopwatch.** `RoutineEditScreen` gained a
   "Durata cardio" (minutes) picker for CARDIO exercises, repurposing
   `RoutineExercise.timePerSetSeconds` as a single total block duration instead of hiding it
   entirely. `CardioExerciseViewModel` fetches this from the owning routine at session time
   (same lookup pattern `SupersetViewModel` already used for rep ranges, including the
   fixed-daily-routine case) and `startBlock()` now counts *down* from it instead of up from
   zero — continuing into negative/overtime past zero rather than auto-stopping, since the
   countdown is a pacing aid, not an enforced cutoff. Only an explicit "Termina cardio" tap
   ends a block, exactly as before.
3. **Fixed a real type-label bug in `ExerciseCard`**, found while implementing the above:
   the exercise-type badge used `if (type == FORZA) "Strength" else "Stretch"` — a CARDIO
   exercise silently showed "Stretch" as its label, since the check was a binary `if/else`
   rather than an exhaustive `when` the compiler could have flagged. Fixed to a `when` over
   all three types; see the new CONVENTIONS.md note about preferring exhaustive `when` over
   `if/else` for any `ExerciseType` branch specifically to catch this class of bug at
   compile time going forward.

## Phase 44 — Cardio duration: routine-only, long-press ×10

Reverted Phase 43's `Exercise.defaultDurationSeconds` (catalog-level default duration,
`ExerciseEditScreen`'s "Durata cardio di default" picker) — the duration is set per routine
only now, in `RoutineEditScreen`'s existing "Durata cardio" picker, no catalog-level field.
That picker also switched from plain `RoundStepButton` +/− to `ScrollPickerInput` with
`longPressRepeatStep = 10.0`, so holding either button jumps 10 minutes at a time — same
widget and behavior already used for the weight picker on strength sets (`SupersetScreen`).

## Phase 45 — Birth year replaces the plain Age field

Removed `UserProfile.age` entirely — birth year (`UserProfile.birthYear`) is now the sole
source of age for every age-dependent formula (Keytel calories, Tanaka HRmax, Banister
TRIMP, VO2max, BIA body-fat %), via the previously-unused `UserProfile.effectiveAge`
(`birthYear`-derived, recomputed from the current year each time; falls back to a fixed
default of 30 until `birthYear` is set — same practical default the old `age` field always
shipped with). This also fixes a real, previously-undetected bug: `effectiveAge` existed
since birth-year support was added but was never actually called anywhere — Keytel, TRIMP
(via `UserProfile.hrMax`), VO2max (via `hrMax`), and BIA body-fat % all read the plain `age`
field directly, silently ignoring `birthYear` even when set. Only the live HR-zone widget
(`HrZoneCalculator.estimatedMaxHr`) already preferred `birthYear` correctly. Now all five
consumers go through `effectiveAge`/`hrMax`, so setting birth year actually affects every
formula, not just one.

`ProfileSection` (`HeartRateScreen.kt`) lost its "Age" picker; "Birth year" is now the
primary, always-shown field (no longer labeled "optional") alongside Height. The HRmax
caption below distinguishes an unset birth year ("Imposta l'anno di nascita per calcoli
accurati") from a real one, rather than silently showing a Tanaka estimate as if it were
authoritative either way. `HrZoneCalculator.estimatedMaxHr` was simplified to take an
already-resolved `age: Int` instead of duplicating the birthYear-vs-fallback resolution
logic itself — `UserProfile.effectiveAge` is now the only place that resolution happens.

## Phase 46 — PolarManager reads UserProfile fresh, no more stale weight

Found while double-checking Phase 45's age fix for a similar bug with weight:
`PolarManager.userProfile` was a manually-synced **cached copy** (`private var`, read once
at construction), kept in sync only when `HeartRateViewModel` observed a scale weigh-in
finishing (`ScaleConnectionState.CONNECTED → DISCONNECTED`) and explicitly called
`polarManager.updateUserProfile(refreshedProfile)`. If an HR session was already running in
the background (`PolarStreamingService`) when the user weighed in — or any time
`HeartRateViewModel` simply wasn't alive/collecting at that moment — Keytel calorie
calculations kept using the previous, stale weight instead of the just-recorded one, with no
way for the user to notice.

Fixed the same way as `effectiveAge`: `PolarManager.userProfile` is now a computed property
that reads `UserProfileRepository.get()` fresh on every access instead of caching. This is
cheap even at the ~1Hz HR-sample rate `accumulateCaloriesAndTrimp()` runs at, since
SharedPreferences is already in-memory-cached by Android after the first read — no new IO
cost, just removes the staleness window. `PolarManager.updateUserProfile()` became
unreachable (nothing left to assign into a computed property) and was deleted, along with
its three call sites in `HeartRateViewModel` (`updateGender`, `updateBirthYear`, and the
scale-disconnect handler) — `profileRepo.save()`/`_uiState` updates there are unaffected,
only the now-redundant `PolarManager` bridge call was removed.

BIA body-fat % (`BodyCompositionCalculator`, via `BleScaleManager`) was already unaffected —
it always used the freshly-averaged weight from the current BLE weigh-in session directly,
never routing through `UserProfile.weightKg` at all.

## Phase 47 — Drop calorie count from in-workout HR bar; remove recovery semaphore

Two `HeartRateBar` UI elements removed per user request. Calorie count: was shown live during
exercise execution (every screen that embeds `HeartRateBar` — strength, cardio, superset,
stretch, and the active-routine overview); the underlying `sessionCalories` StateFlow and its
consumers elsewhere (session save, `SessionProgressScreen`'s own independent calorie card,
`ActiveRoutineScreen`'s post-completion `ProgressSection`) are untouched — only the `HeartRateBar`
display during exercise execution was removed, so calories are still visible on the session
summary screen. Recovery semaphore: the red/yellow/green `Semaphore`/`SemaphoreLight`
composables and their call site are deleted outright, along with the public `RecoveryState` enum
and `PolarManager.recoveryState` StateFlow — nothing else in the codebase read that StateFlow.
`PolarManager.updateRecoveryState()` is kept (renamed in spirit, not in name) as an internal-only
function: it still drives `isRecovering` reset and the `rmssd` StateFlow (used elsewhere for HRV
display), it just no longer computes or exposes a three-way recovery state. The independent HRR
delta pipeline (`pendingHrrPeaks`, `_liveHrrLast`) and peak-detection loop are unaffected — they
never depended on the semaphore.

## Phase 48 — Live HR-zone trace chart

New `HrZoneTraceChart` on the active-routine and cardio-exercise screens (always visible when
the strap is connected, not gated on the cardio timer). Vertical axis is %HRR with the Z1-Z5
bands drawn **proportionally** to their real Karvonen spans, so the dot's height agrees with
the `Z3 · 74%` chip `HeartRateBar` already shows; horizontal axis is time, with "now" pinned at
the right edge and the trace growing leftward over a ~90s window. The current-value dot is
tinted with its zone's colour over a white backing ring so it stays legible against its own band.

To avoid the two halves drifting apart, both share a single source of truth:
`HrZoneCalculator.ZONE_BOUNDARY_FRACTIONS` (extracted from what was an inline literal list in
the classifier) drives both the BPM cutoffs and the chart's bands, and
`PolarManager.HR_ZONE_TRACE_MAX_POINTS` is public so the chart right-anchors on exactly the
buffer size the manager fills. The rolling `hrZoneTracePercents` buffer lives on the
`@Singleton` manager rather than in a screen/VM, so the trace survives navigation between the
routine and cardio screens instead of restarting empty on each open. The axis runs to 110% HRR
rather than 100% so a deep-Z5 effort isn't clipped flat when true max HR beats the age estimate.

## Phase 56 — Recupero ECG via riconnessione

- **Escalation a disconnect+reconnect quando l'ECG non parte**: il 2026-07-08 il Polar H10 si è connesso ma l'ECG non è mai partito — i log mostravano un loop infinito `REQUEST_MEASUREMENT_START → ERROR_ALREADY_IN_STATE → restart` ogni ~2 s per l'intera sessione, con un file ECG finale di 20 byte. Causa: il `dispose()` Rx dello stream non manda uno STOP al sensore, che resta bloccato nello stato "measuring"; ritentare lo stesso START fallisce identico all'infinito. `PolarManager` ora conta i restart consecutivi senza sample (`ecgRestartAttempts`) e, oltre `ECG_MAX_RESTARTS` (3) — o immediatamente su `ALREADY_IN_STATE` — chiama `escalateEcgRecovery()`, che forza `api.disconnectFromDevice()`. Non essendo user-initiated e con sessione attiva, parte il loop di riconnessione involontaria già esistente; al ritorno del feature ONLINE_STREAMING l'ECG riparte pulito. Il contatore si azzera su ogni sample reale e a inizio sessione. Anche i restart del watchdog passano ora per `scheduleEcgRestart` così contano verso l'escalation. Vedi [POLAR.md](POLAR.md#ecg-streaming).

## Phase 57 — VitaFit cloud history import (one-off)

Imported ~2 years of pre-BLE weigh-in history (2024-11-13 → 2026-05-19, 106 days) from the official VitaFit app's cloud account into `gymdata/scale/`, since the app has no export feature and stores history server-side rather than in a local DB (confirmed via a failed `adb backup` and decompiling the APK). The undocumented cloud endpoint (`vitafit-api-eu.66vitafit.com/front/profile/{id}/body_index_per_day/`) was found by MITM-proxying the app's own HTTPS traffic — see [docs/vitafit-cloud-api.md](vitafit-cloud-api.md) for the endpoint, auth, and field mapping. Also deleted 65 days of leftover synthetic debug data (`gymdata/scale/2026/05/28` → `2026/07/31`, all sharing one fixed timestamp) that had been generated during earlier development and were being mistaken for real weigh-ins. This was a manual one-off import, not an in-app feature — no "Import from VitaFit" UI exists or is planned.

## Phase 58 — "Primo dato" badge fixed to use full exercise history

`ActiveRoutineViewModel`'s "primo dato" badge (`isFirstTimeTonnage`) previously judged "is this the first real data point?" by looking only at the immediately previous session of the *current routine* (`previousTonnageByExercise`, built from `getLastSessionForRoutine`). Two bugs followed from that: (1) an exercise with a long, well-tracked history would flash "primo dato" again if the single previous session happened to be `completedEmpty` (skipped/untouched), since a zero/absent tonnage in just that one session looked identical to "never tracked before"; (2) an exercise genuinely new to the user (no history at all) would *not* get the badge unless it happened to already be a key in that previous-session map. Confirmed on-device via `adb shell run-as com.mygymapp` against real `gymdata/history/` files — e.g. "V-grip horizzontal cable row" (`ex-c63b1322`) had 12 sessions of real tonnage from 2026-05-16 to 2026-08-01, then one `completedEmpty: true` session on 2026-08-07, which would have made the next real entry wrongly show "primo dato". Fixed by adding `exercisesWithPriorTonnage`, computed once per routine load from each exercise's *full* history via `WorkoutRepository.getSessionsForExercise()` (already index-backed, cross-routine, excludes `completedEmpty`/zero-tonnage sessions), and redefining `isFirstTime` as "not in that set AND current tonnage > 0" instead of inspecting only the previous session. `previousTonnageByExercise`/`previousBestE1RMByExercise` (used for the vs-last-time % change) are unchanged — they correctly still mean "the immediately previous session," a different question from "has this exercise ever had real data."

## Phase 59 — HR notification resurrected after swiping the app away

`onTaskRemoved()`/`PolarManager.disconnect()` already looked complete — stop the foreground service, dispose the Rx streams, call `api.disconnectFromDevice()` — yet the BPM notification kept reappearing seconds after swiping MyGymApp out of Recents while the H10 was still powered on. Root cause: the Polar BLE SDK has its *own* connection-management layer beneath `PolarManager`, independent of the app-level `userInitiatedDisconnect` flag and `scheduleReconnect()` loop, and by default it auto-reconnects a dropped link. `disconnectFromDevice()` only closes the current link — it doesn't stop the SDK from silently reconnecting to the still-nearby, still-on H10 moments later, which fires `deviceConnected()` again and calls `PolarStreamingService.start()`, resurrecting the foreground notification (and the process) after the user believed the app was closed. Fixed by calling `api.setAutomaticReconnection(false)` right before `disconnectFromDevice()` in `PolarManager.disconnect()` (covers both `onTaskRemoved` and any other user-initiated disconnect), and `api.setAutomaticReconnection(true)` in `connectToDevice()` so a genuine mid-workout drop (screen lock, brief out-of-range) still auto-recovers as before.

## Phase 60 — hrr60s discards non-monotonic "recovery" windows

Server-side analysis of synced sessions (cross-checked against HRR computed independently from raw ECG) found `hrr60s` was systematically underestimated: the peak-detection/HRR logic in `PolarManager` (`detectPeakAndTriggerRecovery()`) took `delta = peakHr − hr_sample_at_or_after(peak+60s)` unconditionally, but users frequently don't actually rest for the full 60s after a qualifying peak — they move on to another exercise, walk around, talk — so the +60s sample often reflects new activity rather than passive recovery, silently pulling many sessions' `hrr60s` near or under the 12 bpm "abnormal" clinical threshold for an otherwise well-trained subject. Fixed by porting the monotonicity/rebound check already implemented server-side in `MyGymApp_server/app/ecg_analysis.py`'s `_hr_recovery_at`: genuine passive recovery is (near-)monotonically decreasing, so before accepting a delta, `isMonotonicRecovery()` walks the session's raw `hrSeries` between the peak and the +60s sample tracking a running minimum, and discards the delta if HR ever rebounds more than `HRR_REBOUND_TOLERANCE_BPM` (8 bpm — looser than the server's 5, since `hrSeries` here is raw/unsmoothed rather than 12s-smoothed) above that minimum. The pure walk itself lives in a new `isMonotonicHrRecovery()` (`data/polar/HrRecoveryMonotonicity.kt`), split out of `PolarManager` specifically so it could be unit-tested without the rest of that class's Hilt/BLE dependencies — this is also the app's first JUnit test (`app/src/test/`, `libs.junit` wired into `app/build.gradle.kts`, none existed before). Discarded-delta counts are tracked per session (`hrrDeltasDiscarded` / `PolarManager.hrrDiscardedCount()`) and logged at session-save time in `ActiveRoutineViewModel`, to gauge how often users don't actually rest during the measurement window. See [docs/POLAR.md#hrr-heart-rate-recovery](POLAR.md#hrr-heart-rate-recovery).

## Phase 61 — Switch exercise mid-session

New "Switch exercise" button (discreet icon, top-right of the exercise screen — not the routine editor) lets the lifter swap a slot's exercise for a same-bodypart, same-type alternative mid-session, without polluting the originally-planned exercise's history when a machine is occupied or motivation is elsewhere. Eligible only while the slot has zero recorded sets (`WorkoutExercise.isSwitchEligible()`, reusing the same per-set-type "has real data" check the ghost-session guard already had — `hasNoRecordedSets()`); once switched, or once a set exists, the slot locks for the rest of the session — no re-switch, not even back to the original. Candidates come from `ExerciseRepository.getSwitchCandidates()`, filtered to the current exercise's bodypart+type and excluding anything already occupying a slot in this session, surfaced through the existing `ExercisePicker` route extended with optional `bodypart`/`type`/`excludeIds` query params (still a no-op for the original RoutineEdit picker). The mutation itself — `WorkoutSession.withExerciseSwitched()` — is a single shared extension function re-verifying eligibility server-side, called from the three exercise ViewModels (`StrengthExerciseViewModel`/`StretchExerciseViewModel`/`SupersetViewModel.switchExercise1`/`2`, superset sides being independent slots), each of which saves the result itself — this is the only code path that ever writes the switch to disk. The routine on disk is never touched — only the session's `WorkoutExercise` gains an optional `substitutedFor: <originalExerciseId>` field (backward-compatible, `null` on old sessions, shipped to the sync server unchanged inside the raw session file) — so the next session from the same routine proposes the original exercise again by default. Progression stays correct because `getSessionsForExercise` (used by the exercise screens' previous-set preview) is already global/cross-routine; the one extension needed was `ActiveRoutineViewModel`'s precomputed per-routine tonnage/1RM maps, which now get an on-demand entry for the switched-in exerciseId. Exercise screens re-navigate to the same route with the new exerciseId (rather than mutating state in place) since their `init{}` loads everything one-shot from `SavedStateHandle`.

**On-device bug found right after the first build**: the switch saved correctly to disk, but returning to the active-routine list still showed the *original* pre-switch exercise as "to do." Root cause — `ActiveRoutineScreen`'s list and the exercise screen are two independent ViewModels, each with its own in-memory copy of the session; `ActiveRoutineViewModel` builds its list once at session start and has no way to learn that a different ViewModel rewrote the file later. Fixed by having the exercise screen also post a `savedStateHandle` result (`"switchedExerciseIds" = "oldId,newId"`, same pattern as the existing `completedExerciseId`) onto the `ActiveRoutine` back-stack entry before re-navigating; a new `ActiveRoutineViewModel.applyExerciseSwitch()` observes it and patches its in-memory list to match the already-saved file (it does not write to disk itself — the exercise screen already did). See [docs/CONVENTIONS.md#switch-exercise](CONVENTIONS.md#switch-exercise) ("Two ViewModels, one session file") for the full account — this is the trap to remember for any future in-session mutation that can originate from a screen other than `ActiveRoutineScreen` itself.

## Phase 62 — Readiness box slimmed down

The readiness card on the Heart Rate screen was showing five numbers, two of which were noise. Removed `LnRMSSD` (an intermediate of the readiness computation — the readiness label above it already *is* its interpretation, and the raw log value means nothing at a glance); it's still computed, persisted and synced, just no longer displayed. Removed the kcal + TRIMP row that sat immediately above the card: on this screen the strap is connected but no workout is running, so they're permanently pinned at ~1 kcal / 0 TRIMP — they remain where they carry information, on the active-routine and session-progress screens. What's left — resting HR, VO2max and steps — went from `bodySmall` to `titleMedium`, and VO2max gained a leading icon (`Icons.Default.Air`) to match the heart and footsteps icons next to the other two.

Steps changed meaning, not just size: the box showed `stepsAvgPerDay`, the checkpoint-diff average whose window depends on what time yesterday's and today's readiness tests happened to be taken (and which silently becomes a multi-day average if a day is skipped). It now shows `stepsPreviousDay` — yesterday's complete local calendar day, midnight to midnight, read straight from Health Connect via a new `HealthConnectStepsReader.previousDayTotal()` independent of the checkpoint. A whole day is comparable day to day; the average was not. The checkpoint fields are still computed, persisted and synced unchanged (the server has the cross-day history to make use of them) — `stepsPreviousDay` is a new nullable field alongside them on `ReadinessEvent`, in the readiness Markdown frontmatter, and in the sync envelope, so the server needs one more nullable column (`steps_previous_day`). Same null-never-zero rule as the other step fields. See [SYNC.md § Daily step average](SYNC.md#daily-step-average).

## Phase 63 — Readiness BPM sparkline, superset PR fix, warmup moved to session bottom

Three independent fixes/additions. **Readiness BPM sparkline**: the 60s "lie still" HRV measurement already tracked `readinessMinHr` but discarded every other sample; `PolarManager` now also collects a per-second `readinessBpmTrace` for the duration of the measurement (cleared in `startReadinessMeasurement()`, carried onto every `_readinessResult` update including the final one) and exposes it as `ReadinessResult.bpmTrace`. `HeartRateScreen` renders it as a small `ReadinessBpmSparkline` (min/max/Δ labels + a plain `Canvas` line, no external chart lib) under the recommendation text, shown only when the trace has ≥2 points — absent when the card is showing a reused earlier-today measurement, since the trace itself is never persisted, only held for the live measurement's lifetime.

**Superset PR badge was computing a different "PR" than the standalone exercise screen.** `StrengthExerciseViewModel.tonnagePr` — the reference definition — is all-time (`getSessionsForExercise(id, Int.MAX_VALUE)`), across every non-excluded session (`!excludeFromTonnage`, so both warmup and daily sets are out), picking the single set with the highest **tonnage** (`reps * weight`). `SupersetViewModel.prSet1/2` instead searched only the last 30 sessions, required an exact category match against *today's* slot (warmup/daily/normal), and ranked by **weight alone** (reps as tiebreaker) — so the same exercise could show two different "PR"s depending on whether it was opened standalone or inside a superset. Replaced with a `tonnagePr()` helper mirroring `StrengthExerciseViewModel`'s exactly (all-time, tonnage-ranked, `!excludeFromTonnage`). PRs are not scoped by rep range — the badge is the best tonnage set ever, independent of what rep range the slot happens to be configured for today; that was already correct and unchanged.

**Warmup moved to the bottom of the session.** `ActiveRoutineViewModel.init` built the session as `warmup → fixed-daily → normal`; reordered to `fixed-daily → normal → warmup` so the screen leads with what actually counts and warmup trails at the end. Display-only — `SessionExerciseCategory`, `excludeFromTonnage` resolution, and the routine's own on-disk `isWarmup` leading-prefix convention (still used by the routine editor) are unaffected. See [CONVENTIONS.md § Injected into every session](CONVENTIONS.md#fixed-daily-exercise-container).

## Phase 64 — Local test gate + first real unit test suite

Repo had zero automated safety net beyond one regression test (hrr60s monotonicity, Phase before this). Added a tracked pre-commit hook (`scripts/git-hooks/pre-commit`, symlinked into `.git/hooks/pre-commit` — that directory isn't tracked, so each clone installs it once) that runs `./gradlew test` and blocks the commit on failure; `git commit --no-verify` skips it for WIP commits. No GitHub Actions — the app has no CI today, this is a local-only gate. Alongside it, five new JUnit test files cover the pure-logic code most at risk of silently corrupting data or drifting from the sync server: `WorkoutParserRoundTripTest` (toMarkdown/fromMarkdown fidelity — this parser *is* the entire session persistence layer, see [STORAGE.md](STORAGE.md)), `WorkoutSessionSwitchExerciseTest` (the "Switch exercise" eligibility guards and mutation from Phase before-before), `HrZoneCalculatorTest` (Karvonen %HRR zone boundaries, must stay in lockstep with the server's `compute_hr_zone_minutes`), `TonnageMathTest` (Epley 1RM estimate, bodyweight-set exclusion), and `BodyCompositionCalculatorTest` (BIA regression clamping). All target JVM-pure classes with no `Context`/BLE/file-I/O dependency — nothing here needed Robolectric or instrumentation. CLAUDE.md now instructs future work to add/update a test under `app/src/test/` in the same change whenever non-trivial logic changes, rather than as a follow-up. See [CONVENTIONS.md § Local test gate](CONVENTIONS.md#local-test-gate).

## Phase 65 — Gitgraph Sunday-column clip fix

`GitgraphView`'s Sunday column (the 7th, rightmost) was rendering visibly narrower than the other 6 — not an illusion, confirmed by pixel-measuring a device screenshot (6 columns at 111px, Sunday at 92px). Root cause: `cellSize` was derived from `BoxWithConstraints.maxWidth` accounting only for the outer `horizontalPadding`, but every row (header, history rows, schedule row) additionally applies its own `padding(horizontal = 3.dp)` — 5.dp for the powerlifting-week row, which draws a 2.dp border before its 3.dp padding. That inset was never subtracted from the `cellSize` formula, so the true per-row width budget was smaller than what 7×cellSize + 6×spacing assumed; the last column absorbed the whole shortfall and got clipped. Fixed by subtracting a shared `rowHorizontalInset = 6.dp` in the formula and normalizing the powerlifting row's border+padding to 3.dp/side (border 2.dp + padding 1.dp) to match the plain rows exactly — `cellSize` is computed once and shared across all rows, so every row must consume the same horizontal space. Also reduced the outer `horizontalPadding` from 12.dp to 0.dp per user request to tighten the grid's side margins.

## Phase 66 — Full-repo review pass

Whole-repo review across code, docs, and README, split across four parallel reviewers scoped to disjoint packages (sync/repository/service/util, polar/scale/model/parser, screen/navigation/steps, components/theme) plus a docs pass, all on `chore/full-repo-review`. No functional/visual behavior changed except genuine bugfixes, which are called out explicitly below; everything else is refactor-for-clarity, comments, or new tests.

**Bugs fixed:**
- `ExerciseEditViewModel.onCleared()`'s fallback save omitted `isBodyweight` (present in the normal `saveNow()` path) — a teardown that hit `onCleared()` instead of an explicit save (process death, non-back navigation clear) silently reset a bodyweight exercise's flag to `false`, since `Exercise.isBodyweight` defaults false. Now matches `saveNow()`.
- `BleScaleManager.maybeSaveWeighIn()` schedules a delayed `disconnect()` 1.5s after a completed weigh-in via a `Handler` not tied to a specific GATT connection; a fast reconnect within that window could tear down the *new* connection instead of the old one. `connectToDevice()` now clears pending callbacks before opening a new connection — same class of bug as the `StopwatchService.ACTION_START` gotcha in CLAUDE.md.
- Three sync workers (`SyncWorker`, `ReadinessSyncWorker`, `ScaleWeighInSyncWorker`) had a dead `if (currentHash != entry.contentHash) currentHash else entry.contentHash` — both branches always evaluated to `currentHash`, so it read as conditional logic that could never actually take its other branch. Observable behavior was already correct (always sends the freshly-computed hash, per SYNC.md); simplified to a direct assignment with a comment explaining why the hash is recomputed right before sending rather than reused from the ledger.
- `EcgRecorder`'s header KDoc said 16 bytes; the real header (magic 8B + sample rate 4B + timestamp 8B) is 20 bytes, matching `EcgAnalyzer.readFile`'s own arithmetic. Comment-only fix.

**Refactors:** deduplicated a `median()` helper shared by `CardioMetricsTrendLoader`/`ScaleTrendLoader`; extracted a `WeeklyDeltaLabel` composable shared by 4 call sites across `CardioMetricsTrendSection`/`ScaleTrendSection`; cleaned up redundant casts in `ScrollPickerInput.applyChange`; `BodyPartAutocomplete`'s O(n²) "is this the last item" divider check replaced with `itemsIndexed`/`lastIndex`. `data/scale/Esf551Protocol.kt` renamed to `VtrumpSenheProtocol.kt` — the filename referenced an unrelated scale protocol (ESF-551) left over from early reverse-engineering notes; the file's actual contents (`VtrumpSenheProtocol`, `DisplayUnit`, `ScaleReading`) were never renamed to match. No other file referenced the old filename.

**Tests added:** `RoutineParserRoundTripTest`, `ExerciseParserRoundTripTest`, `ScaleWeighInParserRoundTripTest` (round-trip + malformed-input handling — these three parsers had no coverage while `WorkoutParser` already did), `VtrumpSenheProtocolTest` (pure BLE frame-parsing: weight/impedance decode, sentinel values, truncated payloads), `ScaleTrendLoaderTest` (median/weekly-delta/ISO-week grouping logic newly extracted for dedup).

**Docs:** README now mentions the VitaFit scale, Health Connect steps, and self-hosted sync features it previously omitted entirely, and links SYNC.md/vitafit-cloud-api.md from the docs table. ARCHITECTURE.md's package-layout tree was missing `data/scale/`, `data/steps/`, `data/util/AppLogger.kt`, and had `ui/service` positioned outside the `ui/` tree — corrected; Repositories table gained `ScaleHistoryRepository`/`StepLedgerRepository`. SYNC.md's intro still called scale-weighin sync "out of scope for v1, not merged" despite the implementation checklist further down the same document showing it fully shipped — fixed. vitafit-cloud-api.md referenced the (long since merged) `feature/vitafit-scale-ble` branch as if still in progress — updated to point at `data/scale/` directly.

**Suspects flagged, not changed** (uncertain enough that a wrong guess would be worse than leaving them): `SessionProgressScreen`'s `FullscreenLoading()` call omits the Scaffold padding argument that every other screen passes explicitly — likely a minor inset bug, but fixing it changes rendered layout, out of bounds for a no-functional-change pass. `ExerciseListViewModel.deleteExercise()`/`RoutineListViewModel.deleteRoutine()` don't emit `DataChangedSignal` the way their edit-screen counterparts do, but neither appears wired to any UI button currently — looks like dead code, not a live bug. `ScaleHistoryRepository.save()` has no mutex unlike every sibling repository — plausible given "one weigh-in/day, last-write-wins, single BLE scale" but not confirmed intentional.

## Phase 67 — Full-repo review, round two (deep audit)

Follow-up to Phase 66 after being asked to go deeper: re-read every diff Phase 66 produced line-by-line (not just its agents' self-reports), ran a dedicated deep audit of `docs/POLAR.md`/`docs/polar/implementation-guide.md` against all of `data/polar/` claim-by-claim, read `CONVENTIONS.md` end-to-end against the code it describes, and covered files no prior pass had touched at all (`AndroidManifest.xml`, `build.gradle.kts`, `data/steps/`, `MainActivity`/`MyGymApp`/`PermissionsRationaleActivity`, every `data/repository/*.kt` in full, `ui/navigation/*.kt` in full, remaining `data/parser/*.kt`/`data/model/*.kt`).

**Bugs found and fixed:**
- **`MarkdownParser.formatValue`/`serializeYaml`** wrote frontmatter strings as `"$value"` with no escaping. Any user-entered text containing a literal `"` (an exercise/routine/bodypart name like `Push-up "diamond" variant`) corrupted the YAML at write time; every repository's `ensureLoaded()` then silently discarded that file on the next read (`catch (_: Exception) { /* Skip malformed */ }`) — the record just vanished with no error. Now escapes `"`→`\"`, `\`→`\\`, flattens `\n`/`\r` to a space. New `MarkdownParserTest` covers the round-trip. This is the most impactful fix of this pass — it affects every exercise/routine/session name field, not an edge case.
- **`Screen.ExercisePicker.createRoute`** built its query string (`bodypart=$bodypart&type=...`) without URL-encoding `bodypart`, which is free text from `BodyPartAutocomplete`. A bodypart name containing `&`/`=`/`#` would corrupt the "Switch exercise" navigation route. Now uses `Uri.encode`.
- **`SyncLedgerRepository`/`EcgSyncLedgerRepository`/`ReadinessLedgerRepository`/`ScaleWeighInLedgerRepository`**'s `markFailed()` wrote `error.take(500)` straight into a quoted YAML scalar; `error` can be a raw HTTP error response body or exception message from OkHttp, which can contain newlines. A `\n` inside the quoted value would corrupt the whole ledger file (not just that one entry) on the next read, silently resetting all sync delivery state. Now strips `\r`/`\n` before writing.
- **`HeartRateBar.kt`** KDoc referenced a `PolarManager.onSetCompleted` method that doesn't exist — recovery tracking is fully automatic via `PolarManager`'s internal `detectPeakAndTriggerRecovery`. Comment-only fix (found by the Polar sub-agent, applied here since it was outside that agent's allowed path scope).
- **`HealthConnectStepsReader.kt`**: a KDoc block documenting `totalSteps` was misplaced directly above `previousDayTotal` instead of above `totalSteps` itself (both functions had adjacent, confusingly-stacked KDoc comments) — likely left behind by an earlier reorder of the two functions. Reordered so each doc sits over the function it describes.
- **`docs/POLAR.md`**: "readinessResult simply stays at its default (never-run)" was wrong — `PolarManager.maybeStartAutoReadinessMeasurement()` explicitly sets it to `NO_BASELINE` past the 10:00 cutoff. "Both reset to 0 on connect" for calories/TRIMP was misleading — the real reset point is session start (`startHrSeriesCapture`), not connect, precisely so a mid-session reconnect doesn't wipe accumulated values; connect-time reset only fires pre-session. Both corrected (found by the dedicated Polar audit sub-agent).
- **`EcgRecorder.kt`**'s class doc said the raw file is "deleted after the session analysis runs" — stale, describing pre-migration behavior; corrected to describe the current send-then-delete-on-server-confirmation flow (found by the same sub-agent).
- **`docs/polar/testing-checklist.md`**: several sections still described the pre-migration local ECG analysis flow (SessionProgressScreen "ECG Analysis" card, SDNN/pNN50/Poincaré/AFib "saved" values, beats/irregularities compared live-vs-post-session) — all of that moved server-side and these fields stay at zero locally now. Corrected to point at what's actually still computed on-device (`cardiacDriftBpmMin`, `restingHr`, `hrr60s`) and note the rest is server-only.

**Confirmed correct, no change** (a non-exhaustive sample of what this pass verified rather than assumed): every physiological formula/constant in `data/polar/` cross-checked against `implementation-guide.md` (Keytel calories, Tanaka HRmax, Banister TRIMP, Uth VO2max, HRV z-score thresholds, HRR constants, arrhythmia/Poincaré formulas) — all matched exactly. `CONVENTIONS.md`'s claims about `DataChangedSignal`, the `onCleared()`/`clearScope` pattern, `StopwatchService` idempotency, Polar disposables, `ScrollPickerInput`'s gesture-cancellation flag, ghost-session cleanup ordering, and `EcgAnalyzer`/`analyzeSessionEcg` being genuinely dead code (confirmed zero callers) — all verified against the actual code, not just re-stated.

**New test:** `MarkdownParserTest` — the shared YAML serializer had no direct test coverage before (only exercised indirectly through the four per-type parser round-trip tests), despite being the single choke point every on-disk write goes through.

**Suspects flagged, not changed** (same reasoning as Phase 66 — not confident enough to guess): `StepLedgerRepository.recordReadingAndComputeAverage()` advances its checkpoint *before* confirming the Health Connect fetch succeeded — a transient Health Connect failure on a given day permanently loses that day from the multi-day average (though `previousDayTotal`, the value actually shown in the UI, queries Health Connect independently and isn't affected). `EcgSyncLedgerRepository.expireStale()` silently never expires an entry with a missing/unparseable `enqueuedAt` — unreachable via the app's own `enqueue()` (which always sets it), but a theoretical trap for a future schema change.

## Phase 68 — App-start speedup: unify boot maintenance, load gitgraph concurrently

Investigated slow app-open (~2.6s cold-start reported, measured on-device via `adb`). Root cause: `MainViewModel.init` ran `migrateOldSessionFiles()` → `pruneOldSessions()` → `cleanupGhostSessions()` → `cleanupOrphanEcgFiles()` → `loadGitgraphInternal()` fully sequentially, and the three cleanup steps each independently walked all of `history/` re-parsing every session's YAML from scratch — three full parses of the same files on every single app open, before the gitgraph (which needs its own set of parses) even started. On the test device (58 session files) this measured ~9s combined, dwarfing the perceived "1-2s".

`WorkoutRepository.pruneOldSessions`/`cleanupGhostSessions`/`cleanupOrphanEcgFiles` are now one `runMaintenance()` that walks `history/` once, parsing each `.md` file a single time to evaluate all three criteria (prune-by-age, ghost-session, still-valid-for-orphan-ECG-check). `MainViewModel` now launches the gitgraph load as a concurrent child job instead of awaiting maintenance first, so the screen populates as soon as the slower of the two finishes rather than after their sum. `runMaintenance` also throttles itself to at most once per 12h via an mtime sentinel (`history/_idx/.last_maintenance`) — cheap insurance for anyone opening the app more than once in a sitting, though for the reported once-a-day usage pattern the real win is the merged walk + concurrency, not the throttle.

Measured with `adb shell am start -W` (system-reported `TotalTime`, cold start, `force-stop` between runs): **2.6s → ~1.3s**, consistent across repeated runs. Along the way, instrumented timing revealed a secondary, unrelated finding: `withContext(Dispatchers.IO)` blocks can sit for ~1s waiting to resume back onto the main thread during the very first Compose frame after cold start (main thread contention from initial layout/inflation), independent of how fast the IO work itself completes — noted here in case a future pass wants to chase that further (e.g. moving more first-frame work off the critical path), but out of scope for this pass.

## Phase 69 — Active-routine superset row: type color instead of purple, no "SUPERSET" label

In-session superset rows used `colorScheme.primary` (purple/pink) for their border, divider, and a "SUPERSET" caption — visually disconnected from the single-exercise rows, which are bordered by their exercise-type accent color (FORZA orange / STRETCH blue / CARDIO red). Dropped the caption (the stacked pair + divider already reads as a superset) and replaced the purple with the type accent. Since a superset *can* mix types (`toggleSuperset` only blocks crossing the warmup line, not mixing types), the border is a vertical gradient from ex1's accent (top) to ex2's (bottom) — a same-type pair just reads as one solid color; the internal divider mirrors it horizontally at 30% alpha. Both border colors drop to 0.4 alpha once the pair is complete, matching `ExerciseRow`. Also aligned the in-box text styles to `ExerciseRow` (name `titleMedium`, "primo dato" `titleSmall`) and bumped the card's vertical padding/spacing so the row grows taller rather than shrinking the text.

## Phase 70 — Polar drop diagnostics + end-of-routine connection box

After a session that dropped the H10 seven times in ~13 minutes (then ran clean), `app.log` confirmed the app's own reconnect logic was fine — every drop was `BleDisconnected` (radio-level) and auto-recovered in 2–3s — but gave no hint *why* the link died. Added two things. (1) `deviceDisconnected` now logs `rssi=` (strap's last-known value, often stale on Android) and `hrGap=` (ms since the last HR sample) — a gap that grew before the drop points at range/fade, a fresh sample right up to it points at 2.4 GHz interference or a lost electrode contact. (2) Each involuntary mid-session drop is accumulated into `PolarManager.disconnectStats` as a `List<SessionDrop>` (time into session, RSSI, HR-sample gap, per-drop cause guess), and when the end-of-routine screen is opened right after finishing (`justCompleted`) it reads that live off the `@Singleton` and renders `PolarConnectionBox` directly under the server-sync box — a header line (count + whether all auto-recovered) then **one row per drop**: `m:ss · RSSI · gap · → cause`. Hidden entirely when there were no drops.

## Phase 71 — H10 battery: active-hours tracker with auto-detected cell swaps + measured-lifespan average

The H10's reported percentage is a voltage proxy that sits near 3V for most of a CR2025's life, so it carries no usable "hours remaining". Added a wear indicator that actually moves: the current cell's **active hours** shown against **the average measured lifespan of a cell in this setup** — `47 / 68 h` — next to the `%` on the connection screen. Until the first swap there's no average yet, so it falls back to `· 47 h attive · 11 gg`. New `BatteryLifeRepository` persists `gymdata/_sync/battery_life.yml` (local-only) and exposes `PolarManager.batteryLife: StateFlow<BatteryLifeState?>`, updated on every `batteryLevelReceived`. Install/swap detection is automatic — no button: a reported rise of **more than 5 percentage points** versus the previous reading can only be a fresh cell (a coin cell under load never recovers >5%), so it appends the outgoing cell's active-seconds to the lifespan history (guarded by a 2 h `MIN_CREDIBLE_LIFE_SEC` floor so a pull-and-reinsert doesn't skew the mean), then resets the install date to today and the counter to zero — covering the "70% one day, 100% the next" case the user hit after a real swap. `avgLifeHours` is the mean of that history. Active time is the wall-clock gap between consecutive battery callbacks, skipped when it exceeds 30 min (strap off in between): under-counts by at most one interval per session, never over-counts. All logic is the pure `BatteryLifeRepository.reduce`, unit-tested in `BatteryLifeReducerTest`.

## Phase 72 — Home 5th row: show every current-week workout, not just today's

The schedule row (5th row of `GitgraphView`) only upgraded the **today** cell from a static "to do" cell to a real history cell once a session existed. Any other day of the current week — e.g. yesterday, if viewing today — stayed a plain schedule cell, so a workout done yesterday simply didn't appear anywhere on the home screen (the 4 history rows cover only the 4 weeks *before* the current one). `MainViewModel` already fetched `currentWeekSessions` for the whole week but then used only `todaySession`. Fixed by grouping current-week sessions by date (most-recent completed per day), computing each day's outcome via a new extracted `computeDayCell()` helper (same status/tonnage-%/cardio-minutes logic the history loop and today cell use — now shared instead of triplicated), and carrying it on new `ScheduleCell.session*` fields. `GitgraphView` renders a `HistoryCell` for any past current-week day whose `sessionStatus != NONE`, tappable through to its progress view. The today cell is untouched — still driven by the dedicated `today*` params, so `MainViewModel` leaves its `session*` fields empty.

## Phase 73 — Bodyweight exercises: estimated load feeds tonnage / PR / e1RM

Bodyweight exercises (`isBodyweight`) recorded `weight: 0.0`, so `reps * weight` was always 0 — progress in reps (10 → 15 pull-ups) was invisible to `totalTonnage`, `tonnageChangePct`, `isFirstTimeTonnage`, `TonnagePr`, `bestEstimated1RM`, and every session-over-session chart. Fixed by giving each bodyweight `Exercise` a mandatory `bwLoadPercent` ∈ {25, 50, 75, 100} (squat 100, plank 75, reverse sit-up 50, tibialis raise 25), chosen via four `FilterChip`s in the exercise editor; legacy files migrate to 75 in `ExerciseParser`. At exercise-completion time (`StrengthExerciseViewModel.buildStrengthSets`, `SupersetViewModel.buildUpdatedSession`) each bodyweight set's `weight` is **materialized** to `bwLoadPercent%` of the lifter's body weight — from `ScaleHistoryRepository.getLatestWeightOnOrBefore(sessionDate)`, a new month-stepping look-up over the `scale/` tree — rounded to 0.5 kg by the pure, unit-tested `materializeBodyweightWeight` in `TonnageMath.kt`. The raw `bwLoadPercent` + `bwBaseWeightKg` ride along on the set for audit. Because `weight` is now a real positive number, every existing `reps * weight` reader (phone and server) works unchanged — no read-site special-casing, and historical sessions freeze the body weight that was current then. The "Kg" column and per-set weight picker are hidden for bodyweight exercises in both session screens. Sync: the two new set fields flow in the raw session bytes with no sync-layer change; server needs no math change (documented in [SYNC.md](SYNC.md)). Convention written up in [CONVENTIONS.md](CONVENTIONS.md#bodyweight-load-materialize-weight-at-completion-never-at-read-time).

## Phase 74 — Untouched-exercise guard: touch one value → save all shown numbers; touch none → not completed

Fixed-load warmup/daily exercises (PRI 90/90 hip lift, Bulgarian glute, Copenhagen adduction, …) were systematically losing their loads. The old untouched-exercise guard, on a "Complete" tap with no picker touched, saved `completed = true, completedEmpty = true, sets = emptyList()` — so the exercise's numbers were discarded. Next session, `StrengthExerciseViewModel.init`'s prefill walk-back (`firstOrNull { sets.any { reps > 0 || weight > 0 } }`) then found only zeros/empties in that exercise's history and started the UI at `0 × 0`, which got re-saved as empty again: a self-perpetuating loop. Confirmed on-device against real `gymdata/history/` — e.g. `ex-a377364a` had no session with real reps/weight in 3 months. New rule, applied uniformly across `StrengthExerciseViewModel`, `SupersetViewModel` (per side), `StretchExerciseViewModel`:

- **Touch ≥1 value** (any reps/weight picker; for stretch, toggle ≥1 set `done`) → `completed = true`, and **every** set is persisted as shown — touched and still-grey pre-filled alike. This is the point: the lifter shouldn't have to re-key "8 × 30" every session.
- **Touch nothing** → `completed = false`, but `sets` keeps the on-screen pre-fill (not `emptyList()`) so re-entry shows the same numbers. The screen still navigates back.

Because a non-completed exercise can now carry pre-filled `sets`, "empty sets" is no longer a proxy for "not performed", so two checks were re-keyed onto `completed`:
- `WorkoutExercise.isUntouched()` is now just `!completed` (was `!completed && sets.isEmpty()`). `MainViewModel.computeCommonTonnage()` already excludes `isUntouched()` exercises from the day-vs-day comparison, so a non-completed daily's pre-fill can't skew the gitgraph.
- Ghost-session detection (`ActiveRoutineViewModel.onCleared()` + `WorkoutRepository.isGhostSession()`) is now `completedAt.isBlank() && exercises.none { it.completed }` — set data no longer keeps an unfinalized session alive. This also fixes abandoned sessions that merely opened a pre-filling daily surviving boot cleanup (see the 9 stray debug sessions cleaned from disk the same day).

Convention rewritten at [CONVENTIONS.md](CONVENTIONS.md#untouched-exercise-guard-completing-without-changing-anything); `WorkoutSessionSwitchExerciseTest` updated for the new `isUntouched()` semantics.

Also in this phase: the completion save in all three exercise VMs (`completeExercise`/`completeSuperset`) moved off `viewModelScope` onto `clearScope`, with `onCleared()` now `join()`ing the tracked `completionJob` before `clearScope.cancel()`. Navigation tears the VM down right after the tap, so a `viewModelScope` save could be cancelled mid-write by a process death (observed repeatedly during this day's debugging — ~15 app restarts in an hour), losing `completed = true` with `onCleared()` unable to recover it. `clearScope` survives teardown; the join guarantees the write lands. See [CONVENTIONS.md](CONVENTIONS.md#completionsaved-pattern).

## Phase 75 — End-of-session sync box: starts on "checking", confirms receipt with size + time

The "invio al server" reassurance card on the session-completed screen used to open on **"Sync col server disattivata"** (`SessionSyncStatus` defaulted to `SYNC_OFF`) and only correct itself a beat later once `refreshSyncStatus()` had run — a misleading flash when sync is in fact configured and on. New initial state `SessionSyncStatus.CHECKING` ("Verifica connessione al server…", spinner), and the box resolves to `SYNC_OFF` only after we've actually confirmed sync is off. `pollSyncStatusWhilePending()` keeps polling through `CHECKING` too.

On success the box now shows what moved: **"4.2 KB in 0.4 s"** plus the server's own confirmation word — `stored` ("Il server ha confermato la ricezione e l'ha salvata") vs `duplicate` ("Il server aveva già questa versione"). This is a real receipt: the ledger only flips to `SENT` on a confirmed 2xx (`docs/SYNC.md` §1.3 step 4), and the server echoes what it did. `SyncResult.Success` carries `bytesSent` (raw file size) + `durationMs` (wall time of the POST, measured in `SyncApi.postSession`); `SyncLedgerRepository.markSent` persists those plus `serverStatus` into three new optional fields on `SyncLedgerEntry` (`bytesSent` / `durationMs` / `serverStatus`, all default 0/""). Only the session ledger writes them — the readiness/scale ledgers reuse the type and ignore them. `SessionProgressViewModel` reads them back off the ledger entry and hands them to `SyncStatusBox`. Ledger schema + debug preview (`SessionSummaryPreviewScreen`) updated.

## Phase 76 — Readiness card + Polar-connection box: shared, restyled, and in the debug preview

The HRV-readiness UI on `HeartRateScreen` and the Polar strap facts below it were both inline in `ConnectedContent`; they're now `ReadinessCard` and `PolarDeviceBox` in a new `ReadinessCard.kt`, reused verbatim by the end-of-routine debug preview (`SessionSummaryPreviewScreen`).

Readiness card changes: the "Readiness" title is gone; the verdict word (`NORMAL`/`PEAK`/…) jumps from `headlineSmall` to `displaySmall`; the recommendation line shows only its actionable half — `recommendation.substringAfterLast(". ")`, so "HRV within normal range. Proceed with planned workout." renders as just **"Proceed with planned workout."** — centred. Steps lose the "passi" suffix and get a `.`-grouped thousands separator (`12.641`). Under the resting-HR figure sits the raw mean of `bpmTrace` ("media 61 bpm"). The BPM sparkline's header is one centred line: `[57, 70] bpm   Δ 13 bpm`.

The live-HR block at the top of the connected view drops its "BPM" caption under the big number.

`PolarDeviceBox` replaces the old one-line "Connected to … · 88% · 62 / 410 h" row with a boxed `SpaceEvenly` row of three large items: **MAC address · battery % with icon · active-hours / estimated-lifespan h**. The standalone low-battery warning row underneath is unchanged.

## Phase 77 — All-time PR: match the slot's own context (daily / warmup / normal)

The "PR: reps × weight" badge on the strength and superset screens was computed over `!excludeFromTonnage` sets only. That flag is true for **both** warmup sets and fixed-daily entries, so a fixed-daily slot's PR was drawn from the *routine* history of the same exercise (which excludes daily executions entirely) — and vice versa. In practice: Bulgarian glute run daily at 13×16 for weeks, but its badge read "11 × 16" (the best set from its unrelated routine appearances), i.e. a PR sitting *below* the grey pre-filled numbers from last session. Reported from a screenshot.

Fix: introduced `WorkoutExercise.slotContext` (`SlotContext.NORMAL` / `WARMUP` / `DAILY`) — the same three-way split the "previous" pre-fill already did inline with `ex.isDaily == isDaily && (ex.excludeFromTonnage && !ex.isDaily) == isWarmup`. Both `StrengthExerciseViewModel` and `SupersetViewModel` now filter *both* the previous-session lookup and the all-time-PR scan by `ex.slotContext == <current slot's context>`, so a daily slot's PR comes only from prior daily executions, a normal slot's only from normal ones, a warmup slot's only from warmup ones. Four hand-rolled copies of the predicate collapsed to one. New `WorkoutExerciseSlotContextTest` covers the classification (notably: `isDaily` wins over `excludeFromTonnage`).

## Phase 78 — Supersets up to 3 exercises

Supersets were hard-capped at 2 members: the whole feature — `SupersetViewModel`/`SupersetScreen` (`exercise1`/`exercise2`, `sets1`/`sets2`, `repRangeMin1/2`, `prReps1/2`, `switchEligible1/2`, `switchExercise1/2`, …), the `Superset` nav route (`/{exerciseId1}/{exerciseId2}`), `groupSupersets` (which walked the list two-at-a-time), and the pair containers in the routine editor and active-routine screen — was wired to exactly two.

The persisted model didn't change: `RoutineExercise.supersetWithNext` is already a chain flag, so a routine `A(true) B(true) C(false)` was always *storable*, just not *groupable*. `groupSupersets` now folds a maximal run of consecutive `supersetWithNext` items into one group, capped at `MAX_SUPERSET_SIZE` (3) — a hand-edited YAML with 4+ in a row splits (`[A,B,C] [D]`) and the trailing flag is ignored. The routine editor never creates an over-long chain: `RoutineEditViewModel.toggleSuperset` measures the merged segment before linking and no-ops past 3, and the link button hides in the same case. `ExerciseSegment.SupersetPair(i,j)` → `Superset(indices)`, `ExerciseGroup.Superset(ex1,ex2)` → `Superset(exercises)`, `SupersetPairContainer` → `SupersetContainer` (iterates members with dividers). `SupersetViewModel` is now arity-generic: nav arg `exerciseIds` (comma-separated), `members: List<SupersetMemberUi>`, sets interleaved round-by-round across all members, `buildUpdatedSession` keyed on `exerciseIds.indexOf(...)`, one `switchExerciseAt(memberIndex, id)` + one `switchedMember` flow replacing the numbered pairs. `ExercisePicker` switch key generalised to `pickedExerciseIdSide{1..3}`. New `SupersetGroupingTest` pins the run-folding and the cap; `RoutineParserRoundTripTest` gains a 3-member chain case.

## Phase 79 — Per-exercise stats sidecar: `previous` + PR without scanning history

Opening a strength/superset exercise, or starting a routine, meant reading and parsing **every session file that contains the exercise** — twice (once for the grey "previous" pre-fill via `getSessionsForExercise(id, 30)`, once for the all-time tonnage PR via `getSessionsForExercise(id, Int.MAX_VALUE)`) — and for a superset, ×N members. With ~55 sessions per well-trained exercise that's ~110 Markdown parses per strength screen, ~330 for a 3-member superset, all on the IO thread behind `isLoading`. The x2→x3 superset jump was a visible +50%.

New: `history/_stats/{exerciseId}.yaml` — a materialized view holding, **per slot context** (NORMAL/WARMUP/DAILY), the most recent session's real sets (`previousSets` + `previousSessionDate`), the all-time best `reps*weight` set (`pr`), and `hasPriorRealTonnage`. The exercise ViewModels now do one small YAML read (`workoutRepository.getExerciseStats(id)`) instead of the double history scan; `ActiveRoutineViewModel.exercisesWithPriorTonnage` reads the same flag instead of scanning each exercise's history. Read cost per screen open drops from O(exercise history) to O(1).

Maintenance in `WorkoutRepository`: `save()` of a completed session folds it in with an incremental merge (`ExerciseStatsCalculator.merge` — PR compare-and-set, `previousSets` replaced only on real data, no scan); `delete()` and the `runMaintenance()` prune rebuild each affected sidecar from a per-exercise scan **only for a completed session** (an incomplete/ghost session never fed a sidecar, so its deletion invalidates nothing) — this matters because ghost cleanup runs on every routine back-out; a missing or old-`schemaVersion` sidecar is rebuilt lazily on first read, so bumping `ExerciseStats.SCHEMA_VERSION` is the entire migration story. `getExerciseStats` scans **outside** the write lock (only the persist takes it, with a re-check), so the N first-time reads a superset or routine-open fires don't serialize; `SupersetViewModel.init` and `ActiveRoutineViewModel.init` issue them with `async`/`awaitAll`, and the routine open also pre-warms every strength exercise's sidecar (warmup/daily included) so the screen opened next reads a ready file. Derivation lives in one pure object, `ExerciseStatsCalculator`, exercised by `ExerciseStatsCalculatorTest` (12 cases, incl. "a chain of `merge`s equals one `rebuild`") and `ExerciseStatsParserTest` (YAML round-trip incl. the nested list-of-maps). Verified on-device: all sidecars the app generated from real history matched an independent recomputation exactly (PR, previous sets + date, per-context split, bodyweight-materialized weight), and instrumented timing of `ActiveRoutineViewModel.init` showed the stats phase at ~12 ms (14 exercises) and total time-to-render steady at ~220 ms, down from spikes of 2.4 s caused by ghost-delete rebuilds blocking the next open's `save()` on the shared mutex.

## Phase 80 — Home cold start: 2–3 s → ~670 ms

The home screen parsed ~3 months of session files on every open — the visible 4-week window plus a 2-month lookback (so the oldest days had a same-routine "previous" to compare against), 60+ `WorkoutParser.fromMarkdown` calls — to compute 28 day squares (status / tonnage-% / cardio-minutes) and the current-week schedule row.

- **`history/_gitgraph.yaml`** — the 28 history squares, pre-computed. A square depends only on that day's registered session and the previous same-routine session, both immutable once registered, so a square for a day before the current week never changes. `WorkoutRepository.getGitgraphHistory` serves the cache when its `windowStartMonday` still matches (recompute once per week as the window slides, or after a drop; recompute is outside the write lock). `save()` of an in-window completed session, `delete()`, a routine rename, a maintenance prune, and the index migration all drop it. Derivation is one pure object, `GitgraphHistoryCalculator` — `HomeStateLoader` calls the same `dayCell` for the live current-week row so it can't diverge from the cached rows. `GitgraphHistoryParserTest` / `GitgraphHistoryCalculatorTest` (15 cases) pin the YAML round-trip and the rule, incl. "a chain of ... equals a full rebuild"-style parity for the current-week reuse.
- **`HomeStateLoader`** (`@Singleton`) owns the home state. `MyGymApp.onCreate` kicks its `refresh()` so the build overlaps Activity/Compose creation instead of running after it; `MainViewModel` shrank to exposing `loader.state` + the debug-seed flag + boot maintenance. Concurrent triggers (onCreate, screen `LaunchedEffect`, `routinesChanged`) coalesce.
- **Two-phase emit, first-load only.** Cold start emits phase 1 (history rows from the cache + a routine-name-only schedule scaffold, `isLoading = false`) so the screen paints in ~200 ms, then phase 2 (schedule outcomes + `today*`) ~260 ms later once the current-week session files parse. Guarded by `_state.value.isLoading` — a *refresh* (returning to the home) already has complete state and emits once, no scaffold, no flicker.
- **Parsing made concurrent.** `getSessionsInRange` collects in-range files by filename then parses them in parallel. `getLastSessionForRoutine` walks newest-filename-first and stops at the first completed session (+ same-day siblings) instead of parsing a routine's entire history — ~40 parses → ~5.
- **Parser warm-up.** `WorkoutRepository.warmUpParsers()` parses one session file from `MyGymApp.onCreate` on a side coroutine, class-loading snakeyaml / `WorkoutParser` in parallel with the rest of startup.

On-device (real history): the `_gitgraph.yaml` the app generated matched an independent recomputation of all 28 squares exactly (status, %, cardio minutes, routine name incl. an emoji name, session id, per-context comparison). Instrumented timing: cold start to history-rows-visible ~670 ms (was 2–3 s), current-week row filled ~260 ms later, returns to the home ~90 ms. The remaining cold-start tax is JIT/interpretation of the parser path — addressed by Phase 82 (Baseline Profile).

## Phase 81 — Skipped exercise: restore the "completed-empty" state

Phase 74 fixed fixed-load warmup/daily exercises losing their numbers, but did it by making a Complete-without-touching save `completed = false` — which dropped the on-screen "skipped" indicator entirely: back in the active routine the exercise looked exactly as if never opened (full-colour border, "N sets"), and `markExerciseCompleted` bailed on `completed != true` so the row never updated. The neutral grey-border + `Close`-icon "skipped" styling in `ActiveRoutineScreen` (keyed on `completedEmpty`) became dead code, only `CardioExerciseViewModel` still set the flag.

Root cause was conflating two things Phase 74 tied together: the `completedEmpty` *flag* and an empty `sets` *list*. Separated here:

- **Complete-without-touching → `completed = true, completedEmpty = true`, sets = the shown pre-fill** (not `emptyList()`). The exercise closes out of the active list and renders skipped; the retained pre-fill still feeds the next session's walk-back so the warmup/daily regression stays fixed. Uniform across `StrengthExerciseViewModel`, `SupersetViewModel` (per member), `StretchExerciseViewModel`. `SupersetViewModel.buildUpdatedSession` lost its now-dead `respectTouch` param.
- **`WorkoutExercise.isUntouched()` is now `!completed || completedEmpty`** — "not performed work" covers both the never-tapped case and the skipped case. `GitgraphHistoryCalculator.computeCommonTonnage` drops the redundant `|| it.completedEmpty`.
- **Ghost-session detection unchanged** (`completedAt.isBlank() && none { it.completed }`): a skipped exercise now keeps a session alive again, same as pre-Phase-74 — the lifter did deliberately tap Complete.
- **"Complete Exercise" button reflects the outcome**: "Completa esercizio" (primary colour) when any value is touched, "Segna come non eseguito" (`surfaceVariant`) when nothing is — so the result is visible before the tap. Superset button keys on whether any member was touched.

Tests: `WorkoutSessionSwitchExerciseTest` (isUntouched semantics) and `WorkoutParserRoundTripTest` (completedEmpty now implies completed, sets retained) updated; `./gradlew test` green (144 tests). Docs: CONVENTIONS.md "Untouched-exercise guard" rewritten.

## Future enhancements

- Export / import `gymdata/` as a zip
- R8 / ProGuard minify for release with `-keep` rules for Polar SDK + RxJava
- Consolidate `cache/images/` and `image_cache/` under Coil

## Phase 82 — Baseline Profile: cold start ~580 ms → ~355 ms

Phases 79–80 cut the home's *work* (gitgraph cache, `HomeStateLoader`, concurrent parsing);
what remained was ART interpreting DEX + cold-JITing `WorkoutParser` / `MarkdownParser` /
snakeyaml / the Compose+Hilt runtime *while the user waits* on the first launch after an
install or update. A Baseline Profile removes that: a list of hot classes/methods ships in
the APK/AAB and `ProfileInstaller` has ART compile them **AOT at install time**, so those
paths start as native code.

- **`:baseline-profile` module** — `com.android.test` + `androidx.baselineprofile` plugin,
  `targetProjectPath = ":app"`, `useConnectedDevices = true`. Two instrumentation classes:
  - `BaselineProfileGenerator` — a `BaselineProfileRule` recording the critical journey via
    UiAutomator: cold-start → wait for the gitgraph → open the routine list + a routine
    (`RoutineParser`, exercise resolution) → a history square → `SessionProgressScreen`
    (`getSessionsInRange` over months, tonnage math) → the exercise list → Options. It
    pre-grants every runtime permission (`pm grant`, incl. `health.READ_STEPS`) so no system
    dialog can sit on top of the app and hang the run.
  - `StartupBenchmark` — `MacrobenchmarkRule`, `StartupMode.COLD`, 10 iterations,
    `CompilationMode.None()` vs `Partial(BaselineProfileMode.Require)`.
- **App wiring** — `androidx.baselineprofile` plugin + `androidx.profileinstaller`
  dependency + `baselineProfile(project(":baseline-profile"))`. The committed
  `app/src/release/generated/baselineProfiles/{baseline-prof,startup-prof}.txt` (~22.8 k
  rules, covering `HomeStateLoader` / `WorkoutRepository` / `GitgraphHistoryCalculator` /
  snakeyaml / Compose / Hilt) is merged into `release` `assemble`/`bundle` automatically.
- **`testTagsAsResourceId`** set on the NavHost so UiAutomator can wait on `GitgraphView`'s
  `testTag("gitgraph")` — Compose surfaces it as the bare tag string (`By.res("gitgraph")`).

Measured on the SM-A556B (Android 16), same device, `timeToInitialDisplay` to the home's
gitgraph, 10 cold iterations each:

| Compilation | median | min | max |
|---|---|---|---|
| `None` (no profile) | **578 ms** | 451 | 706 |
| `Partial(Require)` (baseline profile) | **355 ms** | 345 | 407 |

~39 % faster median cold start, and the JIT-driven long tail (spikes to ~700 ms) collapses
to a tight ±30 ms.

**⛔ Regenerating uninstalls the app and destroys `filesDir/gymdata/`** — this happened
during this phase and wiped the maintainer's on-device data. Always `tar` the data off the
device first; the full backup/restore procedure and all the generation gotchas (physical
phone / AOSP image; `benchmark-macro` ≥ 1.4.0 for Android 14+; not in CI) are in
[CONVENTIONS.md § Baseline Profile](CONVENTIONS.md#baseline-profile) and the banner at the
top of [CLAUDE.md](../CLAUDE.md).

## Phase 83 — Post-Phase-82 review: correctness, dedup, docs

A full re-read of the Phase 78–82 diff. No behaviour changes visible to the lifter; the point
was to close correctness gaps and collapse the copy-paste those phases left behind.

**Correctness**
- `ExerciseStatsCalculator` now stores/compares `previousSessionDate` as a bare `YYYY-MM-DD`
  **day key** (`dayKey()`), not a datetime. `rebuild` was writing a full `completedAt` while
  `merge`'s `>=` guard could see a date-only value on the other side — a lexicographic compare
  between the two formats is only accidentally right. New tests: a same-day re-save replaces
  "previous" (the `>=` case), and a stored date-only value vs an incoming datetime.
- `getExerciseStats` only serves a sidecar whose `exerciseId` matches the requested one (it
  already checked `schemaVersion`); a stray/mis-named file can no longer be handed back as
  another exercise's stats. Mirrors the guard `merge` already had.
- `invalidateGitgraphCacheIfInWindow` now also fires for a completed session saved/deleted in
  the cache's **2-month lookback**, not just its visible 28-day window — a back-dated edit in
  the lookback shifts the oldest visible days' "previous" comparison. `runMaintenance` already
  covered the prune case.
- `ActiveRoutineViewModel.applyExerciseSwitch`: a switched-in exercise whose history is only
  completed-empty (skipped) slots no longer gets flagged as "has prior tonnage" (it would
  lose the "primo dato" badge). The history walk now requires a slot with real load, matching
  how `exercisesWithPriorTonnage` is built in `init`.

**Dedup / structure**
- `ExerciseSessionViewModel` (`ui/screen/exercise/`) — new base class for
  `StrengthExerciseViewModel` / `StretchExerciseViewModel` / `SupersetViewModel`. The
  `clearScope` + `completionJob` + `completionSaved` + `onCleared()` teardown was byte-for-byte
  in all three; small drifts between the copies were a real bug source. Subclasses now
  implement only `saveProgressOnExit()` and pass the completion write to
  `markCompletionAndSave { … }`. Cardio VM is deliberately not a subclass.
- `WorkoutRepository.historyMonthDirs()` / `historySessionFiles()` — the `history/` tree walk
  (skip `_idx`/`_stats`, then month dirs) was open-coded in 4 places; now one helper.
  `getRoutineSessionFiles` / `getAllCompletedSessions` / `warmUpParsers` / migration /
  `runMaintenance` all go through it.
- `MarkdownParser`'s nested serializer no longer re-derives indent from `prefix.length / 2`;
  `serializeList` / `serializeMapEntry` take an explicit level. Byte-identical output (all
  round-trip tests unchanged) + a new test pinning the deep list-of-maps-with-inner-lists
  shape the stats sidecar uses.
- `groupSupersets` rewritten with `start`/`end` indices instead of a growing `MutableList`.
- The 4 exercise VMs fetch the active session with `getSession(id, today)` (filename
  fast-path) instead of `getSessionsInRange(today, today).find { … }` (parses every session
  dated today).
- `ActiveRoutineViewModel.finalizeSession` loads the last 12 weeks once, not twice.
- Stats pre-warm in `ActiveRoutineViewModel.init` is capped at 4 concurrent scans
  (`Semaphore`) — a 12-exercise routine on a fresh install was launching 12 full history
  scans at once, on top of boot maintenance.
- `SupersetViewModel` resolves the weigh-in for bodyweight materialization once per session,
  not once per member per save/autosave.
- `ActiveRoutineViewModel` logging unified on `appLogger` (which already tees to `Log`); the
  duplicate `Log.*` + `appLogger.*` pairs and the hardcoded-tag `Log.e("ActiveRoutineVM", …)`
  calls are gone.

**Home**
- `HomeStateLoader`'s phase-1-emit guard is now `everCompleted` (set once a phase-2 state has
  shipped), not `_state.value.isLoading`. A `force` refresh landing between phase 1 and phase 2
  of the first load used to see `isLoading == false`, skip its own phase 1, and leave the bare
  scaffold on screen until its phase 2. The weekday-column routine filter is resolved once and
  shared between the scaffold and the phase-2 cells.

**New pure helper + test**
- `canEnableSupersetLink(segments, index, count)` extracted from `RoutineEditViewModel
  .toggleSuperset` so the "merged chain ≤ `MAX_SUPERSET_SIZE`" rule is unit-tested without the
  ViewModel (`SupersetLinkCapTest`). `groupSupersets` cap tests extended (exactly-max, five
  flags → two chains).

Docs: [CONVENTIONS.md § Derived-data sidecars](CONVENTIONS.md#derived-data-sidecars) and
[§ ExerciseSessionViewModel](CONVENTIONS.md#per-exercise-viewmodels-exercisesessionviewmodel)
added; STORAGE.md sidecar sections updated for the day-key format and the lookback
invalidation; CLAUDE.md "Crucial facts" gained both entries.

## Phase 84 — Full-store backup: exercises + routines join the sync pipelines (phone side)

The Phase 82 baseline-profile wipe was recoverable for sessions/readiness/scale/ECG (all
synced) but **not** for `exercises/*.md` / `routines/*.md` — never synced, and lossily
rebuilt from session YAML (no image links, notes, `day`/`enabled`/warmup flags).
`docs/BACKUP.md` designs a fifth pipeline plus a git-commit-per-push server that closes
that gap; this is its phone side.

**New (`data/sync/`)**
- `RepoLedgerRepository` (`_sync/repo_state.yml`) — mirrors `SyncLedgerRepository` but keyed
  by **relative path** (the slug in the filename changes on rename) and is the only ledger
  that syncs **deletions**: `markDeleted()` writes an `op: delete` tombstone as
  `DELETED_PENDING`, kept (not dropped) so a later re-scan can't resurrect the file
  server-side. `requeueIfChanged()` is a no-op when the exact bytes are already `SENT` —
  that's what makes the push incremental. New `SyncStatus` values `DELETED_PENDING` /
  `DELETED_SENT`.
- `RepoSyncApi` — `POST /v1/repo`, `postUpsert` (raw `.md` bytes as a file part) /
  `postDelete` (envelope only). `stored`/`duplicate`/`deleted`/`already_absent` all count
  as success.
- `RepoSyncWorker` (`@HiltWorker`) + `Scheduler` — expedited on enqueue, 4h periodic
  durability net (added to `MyGymApp.onCreate()`'s batch alongside the other four).
- `RestoreApi` — `GET /v1/manifest` + `GET /v1/file?relPath=…`, the pull-only restore path.

**Hooks**
- `ExerciseRepository.save/delete` and `RoutineRepository.save/delete` now queue the file
  (and, on a rename, tombstone the old `{slug}-{id}.md` path) — non-blocking, after the file
  write, same discipline as the `completionSaved` / `onCleared()` save patterns. Both repos
  gained a `RepoLedgerRepository` + `@ApplicationContext` dependency.
- `ActiveRoutineViewModel.registerRoutine()` fires an expedited `RepoSyncWorker` run so a
  routine edited mid-session lands with its session.
- Options: a "Schede/esercizi" pending bullet, a "Ripristina dal server" action
  (`restoreFromServer()` — confirm dialog, manifest-diff, pull-only, never deletes local
  files, marks pulled files `SENT` so they don't bounce back), and `resyncAll()` now also
  walks `exercises/` + `routines/`.
- **Backup round-trip** check — real round-trip against the user's actual exercises/routines:
  `GET /v1/manifest` → diff → `POST /v1/repo` **directly** (awaited, one per changed file,
  so the server's per-file `stored`/failure is captured) → re-fetch the manifest and
  `GET /v1/file` byte-for-byte. Local ledger set to `SENT` for accepted files
  (`markRestored`). Logic lives in `data/sync/BackupVerifier.kt` (`@Singleton`), run from
  **two** call sites: Options → Debug → "Verifica backup sul server", and the
  **end-of-session summary** (`SessionProgressViewModel`, `justCompleted` + server
  configured — one run on screen open, no retry). Both render the shared
  `ui/components/BackupVerifyBox.kt`: a git-diff-style block, green `+ name` per pushed file
  grouped by category ("N inviati, M invariati" header), red `- name (motivo)` for any
  push-failed / missing / hash-diverged / read-back-mismatched file, then a one-line
  paraphrase of the server response. Also wired into the "Anteprima riepilogo" debug
  screen with sample states (running / clean / with problems / hard-fail). No synthetic
  file, no delete.

  Report format reworked to read like `git diff --stat`: sections **Esercizi** / **Routine**
  / **Sessioni** (no counts in parentheses); each changed exercise/routine shown as
  `<name>  -++` with the name from the file's `name:` frontmatter and only the `-`/`+` runs
  coloured — the counts are a real per-file **line diffstat** (`lineDiffStat`, multiset line
  difference; a new `GET /v1/file` for the server's previous copy before each `POST`). A
  rep-range edit now correctly shows `-+`, not just `+`. **Sessioni** (`history/**/*.md`)
  added as a count-only section (`N/M allineate`, matched by manifest hash, no per-file
  read-back). Each failure renders **inside its own record-type section** (`BackupError`
  gained a `category`) as a red row `<raw-filename> → <reason>`; the section *title* stays
  normal-coloured and only its `(X/Y allineate - N errori)` suffix goes red. Every error is
  *also* written to `gymdata/logs/app.log` (`AppLogger`, tag `BackupVerifier`) for
  `adb`-side debugging. Header renamed "Server backup" + a metrics line under it
  (`📤 <KB/MB> inviati   ⏱ <s>` — `bytesUploaded` / `elapsedMs` added to the report). The
  per-section count `(X/Y allineate)` lives in each header (no bottom Manifest line). New
  `BackupVerifierDiffStatTest` (7 cases).

**Test seam**: `FileManager` gained a test-only `constructor(root: File)` — this project's
unit suite has no Robolectric/Context, so file-based repos are tested against a temp dir.
`RepoLedgerRepositoryTest` covers the incremental no-op, rename tombstone, delete/upsert
ordering, failed-state retryability, and YAML round-trip of a slash-and-dash path key (10
cases).

**Sync toggle semantics reworked** (`data/sync/SyncGate.kt`, `shouldSyncRun`): the
"Sincronizzazione attiva" switch previously only gated the *automatic enqueue*; each
`…SyncWorker.doWork()` then drained regardless, and the 4h periodic net ran whenever the
server was merely configured. A catalogue edit therefore uploaded within seconds even with
the toggle off. Now every worker runs iff `isConfigured() && (isEnabled() || force)`, where
`force` is a WorkManager `inputData` flag set only by explicit actions:
`registerRoutine()` (end of session — forces *all five* workers, so the session drags its
trailing readiness/scale/repo/ECG data with it), "Invia dati in coda", "Verifica backup",
and flipping the toggle on. The periodic net passes `force = false` ⇒ no-op while off.
Separately, `PolarManager` / `BleScaleManager` were gating the *ledger enqueue itself* on
`isEnabled()`, silently dropping a readiness measurement / weigh-in taken while off — now
they enqueue whenever `isConfigured()` and only skip the expedite. New `SyncGateTest` (3
cases). `registerRoutine()` no longer gates the session/ECG enqueue on `isEnabled()` — a
finished workout always syncs if a server is configured.

**Not in this phase**: the server side (`MyGymApp_server` — `POST /v1/repo`, restore
endpoints, `data/raw/` as a git repo) per `docs/backup-server-brief.md`, and the
end-to-end test that needs it. Until the server exists the phone queues but nothing
receives — the CLAUDE.md banner still mandates the tar backup before any install/test op.

## Phase 85 — Superset fixes: no fabricated chain, centered PR badge
Two active-session superset bugs. (1) `ActiveRoutineViewModel.init` drops slots from a
section before grouping — a fixed-daily exercise that's also in the routine leaves the
daily section, a slot for a since-deleted exercise leaves any section. The old plain
`filter` left the *predecessor's* `supersetWithNext = true` pointing at whatever now
followed, so `groupSupersets` built a superset in the live session that the routine never
contained (the two exercises surrounding a removed daily member got paired). New pure
helper `filterBreakingSupersetLinks` (same file as `groupSupersets`) drops the failing
elements *and* clears the forward link of any survivor whose original successor was
dropped; `clearTailLink` still runs after it for section boundaries. `existingExerciseIds`
is now resolved once up front instead of a per-slot `getById` inside the filter. New
`FilterBreakingSupersetLinksTest` (8 cases). (2) `SupersetScreen`'s PR badge was left-
aligned and formatted `PR 8x80`; now `textAlign = TextAlign.Center` + `PR: 8 x 80`, matching
`StrengthExerciseScreen`.

## Phase 86 — Active-routine badges: fixed-daily strength gets %, all stretch gets seconds
The right-hand status badge on a completed exercise in the active-routine list previously
only ever appeared for **normal** FORZA slots (`+14% T / +3% RM`, or `primo dato`). Two
gaps closed:
- **Fixed-daily strength** now gets the same T/RM change badge. Its baseline is read from
  the exercise-stats sidecar's **`SlotContext.DAILY`** entry (not the previous routine
  session, which need not even contain the fixed-daily exercise) — the same like-with-like
  rule `StrengthExerciseViewModel` already uses. `ActiveRoutineViewModel.init` now seeds
  `previousTonnageByExercise` / `previousBestE1RMByExercise` for daily slots from that
  context, and adds daily slots to `exercisesWithPriorTonnage` off the DAILY context's
  `hasPriorRealTonnage`; `markExerciseCompleted`'s gate changed from
  `!excludeFromTonnage` to `category != WARMUP`.
- **Stretch** (daily and normal both) now shows the total seconds actually held this
  session — `sum(timeSeconds)` over the sets toggled `done` — formatted `45s` under a
  minute, `3:00` at or above one, in JetBrains Mono. New `ActiveExerciseUi.stretchTotalSeconds`,
  computed in `markExerciseCompleted`. No comparison/colour — just the value, per the
  request.
The badge-selection chain (skipped X > T/RM change > stretch seconds > `primo dato` > set
count) was extracted into one `ExerciseTrailingBadge` composable so `ExerciseRow` and
`SupersetExerciseEntry` can't drift.

## Phase 87 — Session summary: stretch-time + cardio-time trend charts under the tonnage
The end-of-session screen (`SessionProgressScreen`) previously showed only the total-tonnage
trend. Two more trend charts now sit directly below it, reusing the same `TonnageLineChart`
(single series) and card styling via a new private `MinutesTrendCard` composable:
- **Tempo stretch** — per-session total of `sum(timeSeconds)` over every `ExerciseSet.Stretch`
  of every STRETCH exercise, in minutes, across the same ~12-week / same-routine window as the
  tonnage series.
- **Tempo cardio** — per-session total of `endedAt − startedAt` over every *closed* cardio
  block (blank `endedAt` skipped), in minutes, same window.
Each chart renders only when **this** session (the last data point) has a nonzero value, so a
routine with no stretch never shows the stretch chart and one with no cardio never shows the
cardio chart. New `SessionProgressUiState.sessionStretchMinutes` / `sessionCardioMinutes`,
computed in `SessionProgressViewModel.load()`.

## Phase 88 — Polar BLE Debug screen (mirror of Scale BLE Debug)
Options → Debug gained a **Polar BLE Debug** button next to the existing bilancia one.
`PolarDebugScreen` + `PolarDebugViewModel` (`ui/screen/polar/`) are thin wrappers over
`PolarManager` — scan, list discovered straps with RSSI, connect, disconnect, and a
"Dimentica dispositivo salvato" that calls `KnownPolarDeviceRepository.forget()`. No new
logic: the auto-connect path was already there (`PolarManager.startScan()` auto-connects to
`KnownPolarDeviceRepository.getKnownDeviceId()`; `deviceConnected` re-persists the ID). The
screen exists so that after an accidental reinstall/data-wipe clears that pref — which
stops the strap auto-connecting — the user can re-pair it once from a dedicated place
instead of hunting through the heart-rate screen. Wired via `Screen.PolarDebug` +
`onNavigateToPolarDebug` through `OptionsScreen`.

## Phase 89 — Polar "nessun segnale" state: link vs data-presence, everywhere
When you pull the H10 off the chest band (it loses power) Android keeps the BLE link
"connected" for ~20-30s (supervision timeout) and the SDK's `setAutomaticReconnection`
briefly re-grabs it as the strap dies — so the app showed CONNECTED with a frozen HR long
after the strap was gone. Rather than force a disconnect (which would fight the in-session
auto-reconnect we *want* during a workout), we now surface a **display-only** distinction:

- New `PolarLinkStatus { CONNECTED, NO_SIGNAL, CONNECTING, DISCONNECTED }` +
  pure `linkStatusOf(ConnectionState, receivingData, noSignalGrace)` (`data/polar/
  PolarLinkStatus.kt`, unit-tested in `PolarLinkStatusTest`, 8 cases).
- `PolarManager` gains `receivingData: StateFlow<Boolean>` — set `true` on every HR sample,
  set `false` by the data watchdog after `DATA_STALE_MS` (5s) of silence. The watchdog tick
  dropped from 5s → 1s (`WATCHDOG_TICK_MS`) so NO_SIGNAL shows within ~1s of the threshold;
  still far below the 15s HR-stream-restart threshold.
- Plus a **post-drop grace window**: on an *involuntary out-of-session* drop
  (`!userInitiatedDisconnect && !hrSeriesActive`), `_noSignalGrace` is set for
  `NO_SIGNAL_GRACE_MS` (15s) and `linkStatus` reports `NO_SIGNAL` even though the BLE link
  is really gone — on this phone the H10 drops the link almost instantly on power-off (no
  20-30s supervision timeout), so without this the UI would jump straight to grey. Cleared
  on a real reconnect, on `disconnect()` / `shutdown()` / BLE-off, else after the timeout →
  `DISCONNECTED`.
- **Known limitation (accepted):** while the grace window is up, the Polar SDK's own
  `setAutomaticReconnection(true)` (needed for mid-workout recovery) keeps re-grabbing the
  browning-out strap for a few seconds — each grab fires `deviceConnected` → briefly green
  again before it drops once more. Fully killing that would mean disabling SDK
  auto-reconnect outside sessions; deferred, since **in-session** behaviour (the case that
  matters) is unaffected — `hrSeriesActive` gates all of this, and mid-session drops still
  go through the 5-min reconnect loop + audible alert + the end-of-routine `PolarConnectionBox`.
- `PolarManager.linkStatus: StateFlow<PolarLinkStatus>` = `combine(connectionState,
  receivingData, noSignalGrace)`, `stateIn` on the existing `readinessScope`.
- **None of this touches the real BLE connection, the stream, or the reconnect loop** — it
  is a view over existing state only.
- New shared `PolarLinkStatusIcon` composable + `polarLinkStatusLabel()` in `ui/components/`
  — single source of truth for the four icons: CONNECTED → Bluetooth (green),
  NO_SIGNAL → ⚠️ (amber), CONNECTING → Sync arrows (amber), DISCONNECTED → LinkOff (grey).
  Replaces the old private `HeartRateStatusIcon` in `HeartRateScreen`.
- Consumers updated: `HeartRateScreen` (`DeviceStatusHeader`), `PolarDebugScreen` (icon +
  label + a raw-`ConnectionState` line for debugging), `HeartRateBar` (stays visible on
  NO_SIGNAL but BPM and the zone chip become a ⚠️; TRIMP keeps its last value so the
  session total doesn't flash to 0 on a brief dropout — used by every exercise screen via
  the shared bar), `LiveEcgCard` (now also hides on NO_SIGNAL, not just DISCONNECTED, so no
  frozen trace). `HeartRateUiState` / `PolarDebugUiState` carry `linkStatus`.

## Phase 90 — Full-store backup: batch endpoints (bulk push, tarball restore)

The server side of the full-store backup (`docs/BACKUP.md`) is now built in
`MyGymApp_server` — including three optional **batch endpoints** that collapse a
backfill / restore / verify from N HTTP round-trips (and, server-side, N git commits) to
one. The phone adopted all three; the single-file endpoints stay as the fallback so an
older server still works.

- **`RepoSyncApi.postBulk`** (`POST /v1/repo/bulk`) — one multipart request for a whole
  ledger drain: a JSON-array envelope of `{relPath, op, contentHash}` plus `file_i` parts
  aligned by index to the `upsert` entries. Response `{"results":[…]}` in request order.
  `chunkForBulk` auto-splits at the server's 500-entry / 50-MB cap; a per-entry `error`
  status is applied to that entry's ledger row only, a whole-request failure retries the
  chunk. `RepoSyncWorker` now drains via one `postBulk` instead of a `postUpsert`/
  `postDelete` loop — the server makes one debounced git commit per burst.
- **`RestoreApi.fetchFiles`** (`POST /v1/repo/files`) — `{"relPaths":[…]}` → a
  `multipart/mixed` response, one part per path (`X-Status: present|absent`,
  `X-Content-SHA256`, raw bytes), parsed with OkHttp's `MultipartReader`.
- **`RestoreApi.fetchTarball`** (`GET /v1/repo/tarball?since=<hash>`) — one gzip'd tar of
  every live file, read by **`UstarReader`**, a ~150-line dependency-free ustar extractor
  (512-byte blocks, GNU `L` long-name + PAX `path=` headers, base-256 sizes; directories
  and unknown typeflags skipped). The response's `X-Manifest-SHA256` is persisted
  (`SyncConfigRepository.lastTarballManifestSha`) for future incremental pulls.
- **`OptionsViewModel.restoreFromServer()`** — tarball first (with `since=null`, an
  explicit restore always wants the full set), falling back to `GET /v1/manifest` +
  chunked `fetchFiles`, then to the per-file `fetchFile` path. Pull-only file writing is
  now a shared `applyRestoredFiles` helper.
- **`BackupVerifier`** — the push list goes in one `postBulk` (previous copies for the
  line diffstats pre-fetched with one `fetchFiles`), and the read-back pulls every
  exercise/routine in one `fetchFiles` instead of a `GET /v1/file` per file.
- Tests: `RepoSyncApiChunkTest` (7 — 500/50-MB split, order preservation, oversized
  single entry), `UstarReaderTest` (9 — short names, unpadded data, GNU long-name, PAX
  path, directory skip, `./` strip, empty archive/file). Branch
  `feature/backup-batch-endpoints`.

## Phase 91 — Bodyweight PR badge shows body weight, not the materialized load

For a bodyweight exercise the "PR: reps × weight" badge on the strength and superset
exercise screens was showing the **materialized** weight — `bwLoadPercent%` of the
lifter's body weight (e.g. `75% × 80 = 60`). It now shows `reps × bwBaseWeightKg` — the
body weight *at the time the set was logged* ("peso corpo in quel momento"), which is what
actually progresses for a bodyweight movement.

- **`PreviousSet.bwBaseWeightKg`** (new field) + **stats sidecar schema v2**
  (`ExerciseStats.SCHEMA_VERSION` 1→2). `ExerciseStatsCalculator.toPreviousSet()` copies
  `ExerciseSet.Strength.bwBaseWeightKg` through into both `pr` and `previousSets`;
  `ExerciseStatsParser` writes the key only for bodyweight sets (non-bodyweight sidecars
  keep their two-key `reps`/`weight` shape) and reads it back with a `0.0` default. No
  migration — the version bump forces every sidecar to lazily rebuild from the `.md` files,
  which already carry `bwBaseWeightKg` per set.
- **PR *selection* is unchanged** — still the highest materialized `reps × weight`; only
  the rendered number changed. `TonnagePr` / `SupersetMemberUi` gained a
  `bwBaseWeightKg` / `prBwBaseWeightKg` field carried to the screen.
- **Strength screen**: bodyweight PR now renders `PR: reps × bwBaseWeightKg`, or
  `PR: reps` alone when the body weight is unknown (legacy set logged with no weigh-in on
  file). **Superset screen**: the PR badge, previously suppressed entirely for bodyweight
  members, now shows for them too when a body weight is on record.
- Tests: `ExerciseStatsParserTest` (+2 — bodyweight base-weight round-trip, non-bodyweight
  key omission), `ExerciseStatsCalculatorTest` (+1 — base weight carried into `pr` /
  `previousSets` on both the rebuild and merge paths).

## Phase 92 — Second PR badge: the set behind the best estimated 1RM

The exercise screens (strength + superset) showed a single PR line above the sets — the
all-time best set by tonnage (`reps × weight`). They now show **two** centered badges,
`RM`ᴾᴿ`: reps × weight` stacked 2dp on top of `T`ᴾᴿ`: reps × weight`, `PR` a small subscript.

- **`ContextStats.rmPr`** (new) + **stats sidecar schema v3** (`ExerciseStats.SCHEMA_VERSION`
  2→3): the single set with the highest Epley estimate (`weight × (1 + reps/30)`) ever
  recorded for this exercise + slot context. It is a *separate* record from `pr` — a heavy
  low-rep single can hold the e1RM PR without holding the tonnage PR. `ExerciseStatsCalculator`
  tracks it alongside `pr` on both the `rebuild` and incremental `merge` paths, by its own
  metric (`estimate1RM` from `TonnageMath.kt`); `ExerciseStatsParser` round-trips it as a
  0-or-1 element list reusing the shared `setMap` shape. No migration — the version bump
  forces a lazy rebuild from the `.md` files.
- **The badge shows the set, not the number.** `RM`ᴾᴿ renders `rmPr`'s own `reps × weight`
  (the set that produced the record) — the computed 1RM is only used internally to *pick*
  that set. The ViewModels pass the raw set through: `RmPr(reps, weight, bwBaseWeightKg)` /
  `SupersetMemberUi.prE1rm{Reps,Weight,BwBaseWeightKg}`. Nothing on the screen calls
  `estimate1RM` any more.
- **Rendering**: a shared `PrBadge` composable (`CommonComposables.kt`) renders each line as
  the metric letter with a small subscript `PR` (`RM` / `T`), then `: reps × weight`. Both
  screens stack them in a `Column(spacedBy(2.dp))`, `RM` on top of `T`, centered. Strength
  screen uses `titleMedium`, the superset card `labelMedium`. For a bodyweight exercise the
  `RM` badge is hidden unless `rmPr.bwBaseWeightKg` is known (the stored `weight` is
  materialized load otherwise) — the tonnage badge's existing bodyweight handling is
  unchanged.
- **Body weight is rounded** on both bodyweight PR badges (strength + superset): a weigh-in
  reading like `79.45` shows as `79`, not two decimals. Only the body weight is rounded — a
  real barbell weight still keeps its `.5`.
- Tests: `ExerciseStatsParserTest` (+2 — `rmPr` round-trip, `rmPr` absent ⇒ null),
  `ExerciseStatsCalculatorTest` (+2 — `rmPr` diverges from `pr` on rebuild, and merge tracks
  it independently).
- Docs: STORAGE.md, CONVENTIONS.md.

## Phase 93 — Sync status visible while sync is ON

The Options sync section only showed the pending-queue breakdown and the "Invia dati in
coda" button **while the toggle was OFF** — on the theory that with sync ON the background
workers drain everything anyway. But that's exactly the moment you want confirmation:
finish a session with sync OFF, turn sync ON, and there was no way to tell whether the
expedited workers actually delivered it.

- **`SyncServerCard` (`OptionsScreen.kt`)**: the status block now renders in both toggle
  states. With sync ON and `syncPendingCount == 0` it collapses to a green
  `CheckCircle` + "Tutto sincronizzato" line with the last-send time; with anything
  pending it shows the same per-type `PendingItemsList` ("Sessioni / Pesate / ECG /
  Schede·esercizi") used while OFF. The "Invia dati in coda" backfill button + its
  progress bar also moved out of the `if (!syncEnabled)` guard — it's the manual escape
  hatch regardless of toggle state.
- No ViewModel change: `refreshSyncStatus()` already populated every field, and
  `pollSyncStatusWhileScreenOpen()` already refreshes it while the screen is open, so the
  green line flips to a breakdown (and back) on its own as the workers run.
- Docs: SYNC.md §1.5.

## Phase 94 — HRV baseline derived from readiness files, not SharedPreferences

**Trigger**: a measurement on 2026-08-31 beeped, showed the "measurement done" box, but
readiness stayed at `BASELINE (collecting) — 1/7 days` and no z-score was computed —
despite 15 historic `readiness/*.md` files on disk. Cause: the rolling HRV baseline lived
**only** in `SharedPreferences("hrv_baseline")` (`lnrmssd_values` / `hrrest_values` CSVs),
the one piece of real user data outside `gymdata/` and thus outside the backup tar and the
sync pipeline. A partial restore that brought back only `gymdata/` (or any `pm clear` /
differently-signed reinstall) wiped it, and the next measurement re-seeded it from one
sample ⇒ `NO_BASELINE`.

- **New `HrvBaselineCalculator`** (pure, unit-tested — `HrvBaselineCalculatorTest`): holds
  the window sizes (`LN_RMSSD_WINDOW = 14`, `HR_REST_WINDOW = 7`,
  `MIN_BASELINE_SAMPLES = 7`) and the z-score → `Readiness` classification +
  recommendation strings, lifted verbatim from the old inline `PolarManager` logic
  (thresholds unchanged: `< -1.5` DELOAD, `< -1.0` LIGHT_DAY, `< 1.0` NORMAL, `> 1.5`
  PEAK, else GOOD).
- **`ReadinessRepository.getLnRmssdHistory()` / `getRestingHrHistory()`**: chronological
  value lists over `getAll()` (one entry per persisted measurement — same as the old
  per-measurement CSV append, including multiple same-day measurements).
- **`PolarManager.finishReadinessMeasurement()`**: the baseline load + VO2max window +
  classification + result publish moved into the existing fire-and-forget
  `readinessScope.launch {}` block (reading the `.md` history is suspending). The last
  `MEASURING` frame stays on screen for the few ms until the final result publishes. The
  four `load/saveLnRmssdToBaseline` / `load/saveHrRestToBaseline` helpers and the
  `hrv_baseline` SharedPreferences store are **deleted** — a stale `hrv_baseline.xml` on
  an existing install is simply ignored.
- **No migration**: the `.md` files already are the history. On-device, the 2026-08-31
  `2ecfc86e.md` was rewritten from `NO_BASELINE` to its correct `LIGHT_DAY`
  (LnRMSSD 3.74 vs 14-sample baseline mean 4.03 / sd 0.28 ⇒ z ≈ -1.03) and re-enqueued in
  the readiness sync ledger.
- Docs: CONVENTIONS.md ("HRV baseline is derived, not stored"), POLAR.md readiness section.

## Phase 95 — "Termina cardio" ends and completes in one tap

The cardio exercise button had two phases after starting a block: "Termina cardio" (which
only closed the block, returning to a `DONE` state) then "Completa esercizio" (which saved
and exited). `CardioExerciseViewModel.stopBlock()` now force-closes the running block,
marks the exercise `completed = true` / `completedEmpty = false` with the closed block, and
flips `_completionSaved` — so a single "Termina cardio" tap both ends the timer and
completes the exercise. The `DONE` button state / "Completa esercizio" label survives only
for the recovery path where a block was left open by a process kill and closed on re-entry
in `init` (normal flow never reaches it). Multi-block cardio sessions are no longer
reachable from the UI, matching how the screen is actually used.

## Phase 96 — "Previous" is split by weighting approach (fixes +5005% change badge)

Copenhagen adduction, reconfigured from a manual `weight: 1.0` placeholder to a bodyweight
exercise (`bwLoadPercent 75` of ~78 kg body weight), showed a **+5005% T / +5945% RM**
change badge in the active-routine list — the app was comparing today's ~1947 kg
materialized tonnage against the last session's ~32 kg placeholder tonnage. The math was
correct; the comparison was not like-with-like. A 4-digit percentage also line-wrapped the
fixed-width badge column into an unreadable smear ("500" / "5" on two lines).

`ExerciseStats` sidecar schema **v4**: `ContextStats.previousSets` / `previousSessionDate`
now hold the most recent real **manual-load** session; new `previousSetsBodyweight` /
`previousSessionDateBodyweight` hold the most recent real **bodyweight** session;
`PreviousSet.isBodyweight` marks each set. `ExerciseStatsCalculator.rebuild` / `merge` route
each session into exactly one slot. All consumers that compare today's work against history
— `StrengthExerciseViewModel` / `SupersetViewModel` grey pre-fill and
`ActiveRoutineViewModel`'s change badge / `exercisesWithPriorTonnage` / `applyExerciseSwitch`
baseline — pick the slot via the new `ContextStats.previousSetsFor(exercise.isBodyweight)`.
When the matching-approach slot is empty the exercise reads as "primo dato" instead of
showing a bogus change. `pr` / `rmPr` / `hasPriorRealTonnage` stay all-time across both
approaches. As a backstop, `TonnageAndRmChange` clamps any `|pct| ≥ 1000` to `>999%` and
widened its number column. Old sidecars regenerate lazily on the schema bump. New JUnit
coverage in `ExerciseStatsCalculatorTest` / `ExerciseStatsParserTest` for the split, the
merge/rebuild agreement across a manual→bodyweight switch, and the YAML round-trip.

## Phase 97 — Cardio chart height cap + unthrottled ghost-session sweep

Two unrelated fixes from testing the cardio screen.

**Cardio zone-trace chart.** It was `weight(1f).fillMaxHeight()`, so on a tall phone it ate
every spare pixel — bleeding into the HR bar above and the countdown below with no visual
margin. Now `HrZoneTraceChart` sizes to 50% of available height, clamped to `[220dp, 400dp]`,
centred between the HR bar and the timer via `Spacer(weight)` on both sides. The `Column`
also gained `navigationBarsPadding()` + 8dp so the "Inizia/Termina cardio" button clears the
3-button system nav bar instead of touching it.

**Ghost sessions surviving between launches.** `WorkoutRepository.runMaintenance` did ghost
cleanup, old-session pruning and orphan-ECG cleanup in one walk, throttled to once per 12h.
The throttle meant a session left unfinalized (app closed/killed mid-workout, no "Termina"
tap) lingered until the *next* 12h window — a debug session from the morning was still on
disk at noon. Ghost cleanup is now split into `deleteUnfinalizedSessions()`, called on
**every** launch from `MainViewModel` before the throttled `runMaintenance` (which keeps the
expensive pruning/ECG pass on its 12h throttle). Per an explicit product decision, *any*
session with a blank `completedAt` is deleted regardless of how many exercises were marked
complete — the app can't tell a crash from a deliberate exit at boot, and the chosen
trade-off is "always clean up". `isGhostSession` collapses to `completedAt.isBlank()`;
`ActiveRoutineViewModel.onCleared()`'s on-exit check drops its old `!hasCompleted` guard to
match. (`WorkoutRepository` is `Context`/file-I/O coupled — no test-harness coverage, same
as the rest of that class.)

## Phase 98 — Self-reported sleep-quality box on the readiness screen

A box above the HRV-readiness card on the Heart Rate screen — one row of five hand-drawn
faces (`Canvas`, mouth curvature from a full frown to a full smile), no words, from "couldn't
have gone worse" (1) to "couldn't have gone better" (5). Placed *above* the readiness card by
request so it's the first thing seen on connect and easy to remember to fill in. Also added
to the debug `SessionSummaryPreviewScreen` so the look can be checked without a real Polar
session.

Tapping a face folds a `sleepQuality: Int?` (1..5, `null` = unrated, same present-but-null
rule as the steps fields) into that day's `readiness/{id}.md`. `PolarManager.setSleepQuality()`
handles both cases: before the 60s measurement is saved it stashes the value for
`ReadinessRepository.save()`; once today's file exists it patches it in place via the new
`ReadinessRepository.updateSleepQuality()` and re-enqueues the event with the readiness sync
ledger. That re-enqueue means the server can see the same `eventId` again with a new
`contentHash` — its existing "changed hash for a known ID = update" rule must apply (see
SYNC.md). `ReadinessSyncApi` carries `sleepQuality` in the multipart envelope alongside the
steps fields. Round-trip + patch coverage in `ReadinessRepositoryTest` (new).

Server side (`MyGymApp_server`): one new nullable `sleep_quality` column on `readiness_events`
(small int, 1..5), read from the envelope or the `.md` frontmatter, upsert-keyed on `eventId`.

## Phase 99 — Cardio zone chart: active-band highlight + per-zone timers

`HrZoneTraceChart` now calls out where the live HR is and how long it's spent in each zone.
The band the current HR falls in is drawn brighter (fill alpha 0.30 → 0.55) with a thin
colour edge; the white %HRR trace is stroked last, over a dark halo, so it stays legible
across the brightened band. Each zone name (Z1..Z5) sits at a fixed x, vertically centred in
its own band, with a rounded badge to its right showing the running `M:SS` in that zone this
session (from the already-existing `PolarManager.hrZoneMinutes` / `HrZoneTracker` — no new
plumbing). A zone not yet visited shows its name only, no badge; the boundary lines lost
their `· <bpm>` suffix.

The drawing half was split out as `HrZoneTraceChartContent(trace, currentZone, boundaries,
zoneMinutes, modifier)` — no ViewModel, no connection gate — so the debug
`SessionSummaryPreviewScreen` can render it with a hand-made trace parked mid-Z3 and mixed
visited/unvisited zones. The old trailing `.fillMaxSize()` on the chart's `Box` was dropped
(it collapsed the chart inside the preview's scrolling column); height now comes from the
caller (`.weight(1f)` on the cardio screen, `.height(...)` in the preview). Pure-Compose
drawing change, no test harness for it — same as the rest of the file.

## Phase 100 — GitGraph cardio days: cardio minutes over a daily-mobility stretch (fixes 60-min cardio day shown as `1m`)

The home GitGraph's day square shows one centred figure with a fixed fallback priority:
strength tonnage % → cardio minutes → stretch minutes. Two bugs in `GitgraphHistoryCalculator.dayCell`:

1. **Priority was tonnage-% → stretch → cardio.** A ❤️ cardio day whose routine also carries a
   fixed-daily "Chest stretch sbarre" (2×30 s, `isDaily: true`) had its 56-minute bike block
   masked by the stretch fallback and rendered as `1m`. Cardio now comes before stretch.
2. **The fixed daily-mobility stretch counted as the day's stretch work.** `stretchMinutesFor`
   now excludes `isDaily` slots — that stretch is in every routine and is a warmup, never the
   point of the day. Cardio is unchanged: every closed cardio block is still summed (a cardio
   warmup and the main ride are both plain `excludeFromTonnage` cardio slots with no flag to
   tell them apart, and summing them was never a complaint).

An earlier cut of this fix filtered *both* figures to `SlotContext.NORMAL`; that blanked every
cardio square, because real cardio slots are `excludeFromTonnage` (→ `WARMUP`), never `NORMAL`.
Reverted to the `isDaily`-only filter on stretch. That broken build had already rewritten
`history/_gitgraph.yaml` at the (then-current) schema 3 with `cardioMinutes` null on every
historical ❤️ day, and the corrected build served it unchanged — so the current week's cardio
day read right while the four history rows stayed blank.

`GitgraphHistory.SCHEMA_VERSION` walked 2 → 3 → **4** (v4 is the same rule as v3, bumped only
to discard that poisoned cache). `history/_gitgraph.yaml` rebuilds lazily on next read, no
migration code. Calculator tests updated + added: the exact ❤️-day repro, a daily-stretch-only
day yielding no figure, and cardio-beats-a-real-stretch-block. This is the fifth pass at this
display rule.

## Phase 101 — Polar HR notification no longer sticks after "end workout + close app + strap off"

Recurring, intermittent bug: finish a workout, close the app, switch the H10 off — the
`PolarStreamingService` "XX BPM" / "Reconnecting…" notification stays on screen forever. Two
independent holes on that exact path, neither hit while the HR screen is driving the connection:

1. **`PolarStreamingService.stop()` used `context.startService(ACTION_STOP)`.** From a backgrounded
   process that throws `BackgroundServiceStartNotAllowedException` (Android 8+ background-start
   limit) and the stop is silently dropped. Added `forceStop()` — cancels `NOTIFICATION_ID` +
   `ALERT_NOTIFICATION_ID` straight through `NotificationManager` and calls `stopService()`, with
   no dependency on being allowed to *start* a service. `stop()` now try/catches the intent and
   always falls through to `forceStop()`, so every teardown path (`disconnect()`, `shutdown()`,
   `blePowerStateChanged`, reconnect-timeout, out-of-session `deviceDisconnected`) is
   background-safe.
2. **The SDK's `setAutomaticReconnection` was left `true` after a session ended.** Only
   `disconnect()` ever turned it off, and the normal end-of-workout path (`registerRoutine` →
   `stopHrSeriesCapture()`) never calls `disconnect()`. With it on, powering the strap off keeps
   the link in `CONNECTING` and the `deviceDisconnected` teardown never arrives — or the SDK
   silently reconnects and `deviceConnected()` re-`start()`s the service. `stopHrSeriesCapture()`
   now does a hard teardown: `forceStop()` unconditionally (a `connectedDevice` FGS has no
   justification with no session running, strap connected or not) **and**
   `api.setAutomaticReconnection(false)`. `startHrSeriesCapture()` reverses both — auto-reconnect
   back on, FGS re-`start()`ed — but only when a strap is already connected as the new session
   begins, so mid-workout drop recovery is unchanged. `connectedDeviceName` is now kept from
   `deviceConnected` for the re-`start()`'s notification text (`_discoveredDevices` is cleared by
   `startScan()` and usually empty by session start).

No new unit test: all four touch points are `PolarBleApi` / `Context` / `NotificationManager`
calls, the same Android-framework coupling that keeps `PolarManager` and `PolarStreamingService`
out of the local suite. `CONVENTIONS.md` "Polar foreground service + reconnection" updated.
## Phase 102 — Assisted-machine exercises (e.g. assisted pull-up/dip)

Added a third weight-loading mode alongside manual load and bodyweight: `Exercise.LoadMode.ASSISTED`.
On an assisted machine the number set on it is *subtracted* from body weight rather than
added — more assistance selected means less real load, so progress looks like the number
going **down**, not up. `ExerciseEditScreen` gained a second switch, "Assistito", mutually
exclusive with "Corpo libero" (`ExerciseEditViewModel.onAssistedChange`/`onBodyweightChange`
now clear each other). Unlike bodyweight's `bwLoadPercent`, there is no per-exercise default —
the assist offset is entered set-by-set in the workout, like a normal weight, because it
changes as the lifter progresses.

The strength/superset weight picker stays visible for an assisted exercise (relabelled
"Assist." instead of "Kg") and always shows the raw machine number, never the net load. On
exercise completion, `StrengthExerciseViewModel.buildStrengthSets` / `SupersetViewModel`
materialize `weight = materializeAssistedWeight(bodyWeightKg, assistOffsetKg)` —
`bodyWeightKg - assistOffsetKg`, clamped to 0, rounded to 0.5 kg, same
`ScaleHistoryRepository` weigh-in lookup as bodyweight — so `reps * weight` tonnage/PR/e1RM
keeps working with no special-casing anywhere downstream (net weight going up is progress,
same direction as any other exercise). The raw offset and base body weight are kept on
`ExerciseSet.Strength` (`assistOffsetKg` + reused `bwBaseWeightKg`) for audit, same pattern as
bodyweight.

The one place that *does* need special handling is the "previous" pre-fill, which must show
the raw assist number back to the lifter, not the net weight — so the exercise-stats sidecar
(`history/_stats/{id}.yaml`) schema walked v4 → **v5**, adding a third `previousSetsAssisted`
/ `previousSessionDateAssisted` slot alongside the existing manual/bodyweight split, same
reasoning as the v4 split (comparing across weighting approaches after a mode switch produced
nonsense change-badge percentages). `pr`/`rmPr`/`hasPriorRealTonnage` stay all-time across all
three approaches, since materialized net weight is directly comparable. `ContextStats.previousSetsFor`
and `.previousSessionDateFor` now take `LoadMode` instead of a bodyweight `Boolean`.

New pure `materializeAssistedWeight()` in `TonnageMath.kt`, unit-tested in `TonnageMathTest`.
`ExerciseStatsCalculatorTest` and `ExerciseParserRoundTripTest` extended for the new mode and
schema. See [CONVENTIONS.md](CONVENTIONS.md#assisted-machine-load-subtract-from-body-weight-materialize-the-same-way)
and [STORAGE.md](STORAGE.md#exercise-stats-sidecar-history_statsexerciseidyaml).

## Phase 103 — Remove routine free-text notes

Dropped the unused per-routine free-text notes field: `Routine.notes` (model), the markdown
body round-trip in `RoutineParser` (routine `.md` files no longer have a body section after
the frontmatter), the "Notes" text field in `RoutineEditScreen`/`RoutineEditViewModel`, and
the routine-side write in `ActiveRoutineViewModel.updateNotes()` (it used to fan out to both
the session and the routine — now it only updates the session's own notes, which is a
separate, still-used feature). `RoutineParserRoundTripTest`'s notes round-trip test removed;
`STORAGE.md` and `FUNCTIONAL_SPEC.md` updated to match.

## Phase 104 — Zero-touch exercise visit no longer locks "Switch exercise"

On-device bug: entering an exercise and backing out without touching anything permanently hid
its swap icon. Root cause — the exercise screens pre-fill every set with the previous
session's numbers, and `saveProgressOnExit()` persisted those pre-fills verbatim as an
incomplete slot, fabricating recorded data (`reps > 0 || weight > 0`) that flipped
`WorkoutExercise.isSwitchEligible()` to false on every later entry. It always struck the first
uncompleted exercise (the one the lifter peeks into) while never-visited slots below stayed
swappable; a long title was ruled out (the icon lives in the `TopAppBar` actions slot,
independent of title length). Fix: shared `ExerciseSessionViewModel.mergeExitSets()` resolves
each set on back-out — touched sets (or explicit completions, which intentionally keep
pre-fills via the completed-empty guard) persist the on-screen value, untouched ones keep
whatever was on disk at entry (zeros for a fresh slot). Wired into
`StrengthExerciseViewModel.saveProgressOnExit()` and `SupersetViewModel.buildUpdatedSession()`;
single-exercise STRETCH slots were already immune (eligibility keys off `done`). New
`ExerciseSessionExitSetsTest` (8 tests, incl. an end-to-end eligibility check that a zero-touch
exit keeps `isSwitchEligible() == true`); `./gradlew test` green. See
[CONVENTIONS.md](CONVENTIONS.md#switch-exercise) ("A zero-touch visit must not lock the slot").

## Phase 105 — Disable Android Auto Backup, docs catch up on server side

Privacy: `android:allowBackup` flipped `true → false` in the manifest (plus comment) so
`sessions/ECG/logs` in `filesDir` and the sync bearer + user profile in `SharedPreferences`
never leave the device via Google Drive / Samsung Auto Backup or `adb backup`. This only
disables the OS backup framework — the app's own uploads to the self-hosted server
(`docs/SYNC.md`, `docs/BACKUP.md`) are normal app I/O over INTERNET and keep working, as do
the manual `run-as … tar` backups in `scripts/install-debug.sh`. `docs/STORAGE.md` §Backup /
export updated to match. Docs: `CLAUDE.md` banner and table plus `docs/SYNC.md` status no
longer say "server side isn't built / WIP" — the server side in `MyGymApp_server` is fully
built (client sync stays opt-in with wipeable config, so the verified tar remains mandatory
before install/test ops).

## Phase 106 — Full-repo scan fixes: parsers, coroutines, BLE, privacy, docs

Second full-repo review pass, all fixed in one change (`./gradlew test` green, 20 new tests):
parsers — `MarkdownParser` closing delimiter must now start on its own line (a `---` inside
a user-typed value no longer splits the YAML mid-scalar); `WorkoutRepository` migration
skips blank-id/date sessions instead of re-indexing phantoms, and `save()` fails fast with
a readable message on blank date; `BatteryLifeRepository` uses safe casts (a hand-edited
YAML reads as null, no exception round-trip). Coroutines — every `catch (Throwable/Exception)`
on a coroutine/worker path rethrows `CancellationException` (`ActiveRoutineViewModel`,
`PolarManager` readiness writes, all six sync APIs with unified `Class: message` reasons,
`EcgSyncWorker`, `HealthConnectStepsReader`); ECG `readBytes` and restore hash/file I/O moved
to `Dispatchers.IO`. Architecture — `CardioExerciseViewModel` finally extends
`ExerciseSessionViewModel` (completions on `clearScope` via `markCompletionAndSave`, exit
save in `saveProgressOnExit`; the old copy lost the write on fast back-out);
`RoutineEditViewModel` saveNow/onCleared race fixed with a single-flight claim;
`EcgRecorder.stop()` is `@Synchronized` + async close (never blocks the BLE thread) and
`isRecording()` is synchronized; `EcgAnalyzer.analyzeSessionEcg` confirmed caller-less and
deprecated (class kept for reference). BLE scale — 30 s scan timeout, named runnables instead
of `removeCallbacksAndMessages(null)`, `weightSamples` synchronized + capped at 600, raw-packet
logs behind `BuildConfig.DEBUG`. Privacy — BLE device ids redacted to last-4 in all logs,
readiness metrics (LnRMSSD/HR/VO2max) dropped from logcat + persistent log, scale packet hex
debug-only, `android:allowBackup="false"`, bogus `POST_PROMOTED_NOTIFICATIONS` permission
removed, sync preflight refuses cleartext HTTP to non-private hosts (`isCleartextToPublicHost`,
private = LAN/Tailscale CGNAT/`.ts.net`/loopback). `!!` cleanups (`GitgraphView`,
`SupersetViewModel`, `ScaleTrendSection`, `ScaleTrendLoader`, `WorkoutRepository`).
Security incident fixed: `artifacts/phone-backup-diagnostics/` (ledgers, `app.log`,
`shared_prefs/sync_config.xml` with the server bearer) was tracked in git — untracked and
`/artifacts/` gitignored here; full history purge follows in Phase 107. Docs — `README`
points at `install-debug.sh` + lists all docs, `STORAGE.md` prefs table rewritten (no more
`hrv_baseline`, added the three missing prefs files), `CONVENTIONS.md`/`CLAUDE.md` updated
for the four-VM base, `FUNCTIONAL_SPEC.md` marked archived, `backup-speed-plan.md` marked
historical. New tests: `MarkdownParserTest` dash-in-value/body dashes,
`SyncPreflightCleartextTest` (5), `BatteryLifeCorruptYamlTest` (4).

## Phase 107 — Bearer-leak cleanup, encrypted sync config, versioning, worker test seams

Security, from the public-repo history audit: `artifacts/phone-backup-diagnostics/`
(ledgers, `app.log`, `shared_prefs/sync_config.xml` with the server bearer) was tracked
in git on a public remote — purged from all history with `git filter-repo` (verified:
zero commits reference the path; force-pushed, remote confirmed clean) and
`/artifacts/` gitignored; the bearer itself was rotated server-side first. `sync_config` now lives in `EncryptedSharedPreferences` (`sync_config_enc`,
Keystore AES256 via `androidx.security:security-crypto`), with a one-time migration from
the legacy plaintext file (deleted afterwards) and a logged plaintext fallback if the
Keystore is ever unusable. Sync preflight refuses cleartext HTTP to non-private hosts
(`isCleartextToPublicHost`: LAN/Tailscale CGNAT/`.ts.net`/loopback allowed, everything
else rejected before the token goes on the wire). Versioning is now a policy, not a
memory: `versionCode` = CHANGELOG phase number, `versionName` = `1.<versionCode>`
(`gradle.properties` is the single source of truth, `1.107` ships this phase), enforced
by `AppVersionTest` in the pre-commit gate, shown in Options → Debug, and stamped into
`install-debug.sh` backup filenames (`docs/CONVENTIONS.md#versioning`). Worker
testability without new deps: pure extractions `gzipEcg` (round-trip tested) and
`partitionRepoPending` (stale-upsert retirement rule tested) with `EcgGzipTest` (4) and
`RepoPendingPartitionTest` (5); full `doWork` coverage stays out of reach without
Robolectric/work-testing (documented, deferred). Also swept: deprecated `Icons.Filled` →
`AutoMirrored` (4 sites), `EcgAnalyzer` injection warning suppressed at the single
dead-code call site. `./gradlew test` green, zero warnings.

Split of `PolarManager`, step 1 (kernels first, state machine later): pure computation
kernels extracted into `data/polar/SessionMetrics.kt` — drift regression slope, Keytel
kcal/min, Banister TRIMP/min, rising-half rule, HRR admission thresholds (single source
of truth, moved out of the manager's companion) — with `PolarManager` delegating
unchanged behaviorally. `SessionMetricsTest` (13 tests, incl. hand-computed Keytel/TRIMP
golden values and an exact-slope drift case) pins numbers previously verifiable only
with a strap on. The stateful half (series capture, HRR queue, recovery semaphore) stays
put for a later step with an injectable clock.

## Phase 114 — Scale weigh-in: last-wins + tail-average weight

`BleScaleManager` saved one weigh-in per connection (first impedance won, later ones
ignored) and weighed the full-session sample average — early ramp-up/movement dragged
the saved weight up to 0.4 kg off the scale's displayed value. Now every impedance
reading re-saves (same-day file overwrite was already last-wins across connections;
now it is within a connection too, weight + impedance + `UserProfile.weightKg`, ledger
re-enqueue included so sync ships the latest version), and the saved weight is the
average of the last 10 samples (`ScaleWeightAverager.TAIL_WINDOW`) instead of the whole
session — smoothing kept, ancient history excluded. Kept the average over a single
"last stable" sample deliberately: the scale's stability flag doesn't line up reliably
with impedance arrival. New `ScaleWeightAveragerTest` (5 tests: empty/short/ramp-up
pollution/exact-window/re-weigh-wins). `./gradlew test` green.

## Phase 115 — Rimozione self-test pesata (verificato on-device 5/5 OK)

Il live test della Phase 114 ha confermato sul telefono che la media tail è più precisa
del vecchio comportamento — rimossi pulsante, `BleScaleManager.captureMode`,
`ScaleWeighInSelfTest` (+ test) e tutto lo stato TEMP in Opzioni. Resta la logica di
produzione (`ScaleWeightAverager` + last-wins). `./gradlew test` green.

## Phase 113 — StepLedger checkpoint trade-off documented

One-line doc change from the phase-112 review pass: `recordReadingAndComputeAverage`
advances the checkpoint *before* fetching — a failed read (or mid-read process death)
loses those steps instead of risking double-counting them next call. Under-counting a
gap beats inflating health data; now stated in code. `./gradlew test` green.

## Phase 112 — Release smoke test + baseline profile regen

Closes out the Phase 111 queue: signed the unsigned release APK with the debug key,
installed it over the debug build (`-r`, same cert, data preserved), and ran the
`docs/CONVENTIONS.md#release-minify` validation protocol end to end on-device —
app launched clean (no `FATAL EXCEPTION`/`AndroidRuntime` in logcat), Options → Debug
confirmed 1.111, Polar self-test 10/10 post-R8, one real sync send succeeded. Then
regenerated the baseline profile against the minified code (`./gradlew
:app:generateBaselineProfile`, ~7 min on-device): 24094 rules, 2337 added / 1081
removed / 86% unmodified vs the pre-minify profile, written straight to the committed
`app/src/release/generated/baselineProfiles/`. The generator's own uninstall/uninstall
cycle and the earlier release install were both covered by a verified pre-op
`gymdata/` tar backup (696 entries), restored onto a fresh debug install afterward
and confirmed intact before this commit.

## Phase 111 — Release minify + keep-rules (baseline regen deferred)

Release builds now shrink + obfuscate (`isMinifyEnabled`, `isShrinkResources`;
`app/proguard-rules.pro` covers Hilt/snakeyaml/Polar/RxJava — app code needs no keeps:
manual YAML casts, manifest-referenced services). `assembleRelease` green, APK 3.7 MB
unsigned. `docs/CONVENTIONS.md#release-minify` defines the validation protocol
(sign-with-debug-key → tar backup → install → self-test 10/10 → real sync) and the
ordering rule (baseline profile regenerates **after** minify, never before). Baseline
regen + on-device smoke need the phone: queued, not done in this change. `./gradlew
test` green, zero warnings.

## Phase 110 — Split step 2: ReadinessMetrics kernels

Same kernels-first pattern as step 1: `filterArtifacts`, `calculateRMSSD` and the Uth
VO2max formula move from `PolarManager` into pure `data/polar/ReadinessMetrics.kt`,
with the manager delegating unchanged behaviorally (`ReadinessMetricsTest`, 6 tests
incl. hand-computed RMSSD/VO2max goldens). The on-device self-test grows with them:
2 new offline checks (now 10/10 on a correct build). The stateful readiness flow
(60 s collection, baseline lookup, persist + sync, sleep patching) deliberately stays
put — it shares `restingHr` state with the session metrics and is verifiable on-device
only in the morning, so moving it blind is worse than leaving it. `./gradlew test`
green, zero warnings.

## Phase 109 — Self-test hunts the strap itself

The Options → Debug self-test button no longer needs a pre-connected strap: on tap it
scans and auto-connects to the known Polar (30 s timeout with countdown, permission
pre-check with a message pointing at the Home screen if BLE was revoked), then samples
60 s of live HR and runs the formula checks. A first-ever strap (nothing known yet)
still goes through the Heart screen once — gym etiquette (no auto-connect to strangers'
straps), and the button says so. New `PolarManager.hasKnownDevice()`,
`polarSelfTestSearching` UI phase ("Ricerca Polar… Ns" vs "Self-test in corso… Ns").
`./gradlew test` green.

## Phase 108 — Polar self-test button (Options → Debug)

Verifying the split without polluting the workout list: a new "Self-test metriche Polar"
button samples 60 s of live HR from the connected strap, then runs the
`SessionMetrics` formula checks (drift, Keytel, TRIMP, peak rules) on synthetic fixtures
and reports `OK/FAIL` per line. Read-only by construction — it only collects
`PolarManager.heartRate` and runs pure functions; no session is started, no history or
sidecar is written, nothing is queued for sync. New `data/polar/PolarSelfTest.kt`
(off-line checks + report formatting) with `PolarSelfTestTest` (3 tests);
`OptionsViewModel.runPolarSelfTest` + Debug card UI follow the existing ECG/step-debug
patterns (double-tap guard, countdown in the button label). `./gradlew test` green.

## Phase 128 — Remove session free-text notes

Follow-up to Phase 103 (routine notes): the per-session notes box is gone too.
Dropped `WorkoutSession.notes` (model), the markdown-body round-trip in
`WorkoutParser` (session `.md` files no longer have a body section after the
frontmatter — old files with a body still parse, the body is just ignored),
the "Notes" `AutoSaveTextField` in `ActiveRoutineScreen` plus
`ActiveRoutineViewModel.updateNotes()` and the `notes` slot in
`ActiveRoutineUiState`. `WorkoutParserRoundTripTest`'s notes round-trip test
removed; `STORAGE.md` updated to match. Exercise notes (`Exercise.notes`, the
description field on the exercise screens) are untouched.

