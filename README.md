# CargoGiri: app Android per corrieri in cargo bike

L'app serve a caricare il giro in modo veloce **inquadrando le etichette dei pacchi**. Legge il codice e l'indirizzo, mette le fermate sulla mappa e le ordina nel percorso più corto.
È tutta basata su strumenti gratuiti: OpenStreetMap, MapLibre, OpenFreeMap, Photon/Nominatim e Google ML Kit, che lavora sul telefono.

## Cosa fa

| Funzione | Come |
|---|---|
| **Scansione dei pacchi** | Inquadri l'etichetta: l'app legge il codice (barre, QR o DataMatrix) e il testo, e aggiunge la fermata con un bip. Se ha dubbi ti mostra l'indirizzo da confermare o correggere. |
| **Corrieri riconosciuti** | InPost, iMile, HRP e ALT hanno regole dedicate. Qualsiasi altro corriere passa in modalità generica (cerca "Destinatario", la via e il CAP). |
| **Codici di smistamento** | Mostra il giro InPost (es. *2DBOL*), la zona e le ultime 4 cifre iMile (es. *K10 · 6714*) e la zona ALT, per trovare subito il pacco nel cassone. |
| **Doppioni** | Lo stesso pacco non viene caricato due volte. |
| **Controllo InPost** | Il codice a barre InPost contiene il CAP del destinatario: l'app lo confronta con quello letto. |
| **Mappa** | Mappa OpenStreetMap con i pin numerati, colorati per corriere, e la linea del percorso. |
| **Ottimizza** | Ordina le fermate per fare meno strada partendo dalla tua posizione. Funziona senza internet. |
| **Percorso reale in cargo bike (GraphHopper)** | Se colleghi un server GraphHopper (cartella `server/`, gratuito), l'app disegna il percorso vero sulle strade e mostra km, minuti in bici e l'**orario di arrivo a ogni fermata**. Il profilo *cargo_bike* evita scale, passaggi stretti, sterrati e pavé. |
| **Navigazione dentro l'app** | *Naviga* apre la mappa di CargoGiri (OpenStreetMap, nessuna app esterna): segue la tua posizione, disegna il percorso in bici e mostra la prossima svolta, anche a voce. Se esci dal percorso lo ricalcola. Il percorso viene dal tuo server GraphHopper se è impostato, altrimenti dal servizio gratuito per bici di OpenStreetMap (routing.openstreetmap.de). |
| **Consegna** | Pulsanti Consegnato e Non consegnato: in navigazione passa da solo alla fermata successiva. *Ottimizza* riordina il giro e apre la mappa con il pulsante *Inizia il giro*. Puoi anche spostare le fermate su o giù. |
| **Aggiunta a mano / condivisione** | Puoi scrivere un indirizzo, oppure condividere un testo da WhatsApp verso CargoGiri. |
| **Luce** | Pulsante per accendere la torcia del telefono durante la scansione serale. |

## Come installarla sul telefono (Android)

L'app viene compilata in automatico da GitHub ogni volta che si modifica il codice.
L'ultima versione si scarica sempre da qui:

**https://github.com/sorvillonello-commits/cargogiri/releases/latest**

1. Sul telefono Android apri il link qui sopra con Chrome. Il repository è privato, quindi entra con il tuo account GitHub.
2. Sotto **Assets** tocca **CargoGiri.apk** e scaricalo.
3. Apri il file scaricato (dalla notifica o da *File → Download*).
4. Android ti avvisa che l'app viene da una fonte sconosciuta: tocca **Impostazioni** e attiva **Consenti da questa fonte** per Chrome, poi torna indietro e tocca **Installa**.
5. Se compare Google Play Protect, tocca **Altri dettagli → Installa comunque** (l'app non è sul Play Store, per questo avvisa).
6. Apri CargoGiri e concedi il permesso per la **fotocamera** (serve a leggere le etichette) e per la **posizione** (serve a ottimizzare il giro da dove sei).

**Aggiornare:** quando esce una nuova versione ripeti i passi 1-4. Si installa sopra la vecchia e il giro e le impostazioni restano.

**Funziona solo su Android** (dalla versione 7.0 in su). Su iPhone non si può installare così.

### Per lo sviluppatore: Android Studio
1. Installa **Android Studio** da developer.android.com/studio.
2. *File → Open* e scegli la cartella del progetto. Aspetta che finisca la sincronizzazione (la prima volta scarica circa 1 GB).
3. Sul telefono attiva le **Opzioni sviluppatore** (tocca 7 volte "Numero build") e il **Debug USB**, collega il cavo e premi ▶ **Run**.

### Come funziona la compilazione
Il file `.github/workflows/build-apk.yml` esegue i test del lettore etichette, compila l'APK e lo pubblica nelle *Releases*.
La firma usa sempre la stessa chiave (`.github/debug-keystore.b64`), così gli aggiornamenti si installano sopra senza disinstallare.
Se la compilazione fallisce, GitHub apre da solo una segnalazione in *Issues* con l'errore.

## Server percorsi (facoltativo)
La cartella `server/` contiene un server **GraphHopper** pronto per Docker, con il profilo **cargo bike** e la mappa di Bologna. Istruzioni in `server/LEGGIMI.md`.

## Impostazioni (⚙ in alto)
- **Inizio CAP della tua zona**: di default `401` (Bologna). Serve a distinguere il destinatario dal mittente. Se lavori in più zone separale con la virgola, es. `401, 400`.
- **Città**: Bologna.
- **Aggiungi subito**: se l'etichetta è chiara, il pacco entra senza conferma.
- **Ottimizza dalla mia posizione**: altrimenti parte dal centro città.
- **GraphHopper**: indirizzo del server, chiave (solo per graphhopper.com), profilo e minuti medi per consegna (servono per gli orari di arrivo).

## Come è fatta (per lo sviluppatore)

```
app/src/main/java/it/cargogiri/
├── parser/LabelParser.kt      lettura etichette (testato, senza Android)
├── scan/LabelAnalyzer.kt      fotocamera → ML Kit (codici + testo) → parser
├── geo/AddressGeocoder.kt     indirizzo → coordinate (Photon, poi Nominatim)
├── geo/RouteOptimizer.kt      ordine delle fermate (vicino più vicino + 2-opt)
├── geo/GraphHopperClient.kt   percorso reale in bici, km, tempi per tratto
├── data/                      fermate e impostazioni salvate sul telefono
├── ui/                        schermate: lista, scansione, mappa
├── GiroViewModel.kt
└── MainActivity.kt
```

**Test**: `./gradlew testDebugUnitTest`. Le etichette di prova in `app/src/test/resources/etichette/` riproducono i layout reali di InPost, HRP, ALT e iMile, con nomi inventati.

### Aggiungere un nuovo corriere
In `LabelParser.kt`:
1. aggiungi il corriere in `enum class Carrier`;
2. in `detectCarrier` aggiungi la parola che lo riconosce (il nome stampato) e/o il formato del codice;
3. se l'etichetta ha un'intestazione particolare per il destinatario, aggiungila a `RECIPIENT_ANCHORS`.

Anche senza questi passaggi, la modalità generica di solito trova l'indirizzo.

## Limiti da sapere
- **Servizi gratuiti pubblici**: Photon e Nominatim (ricerca degli indirizzi) e OpenFreeMap (mappa) sono gratuiti ma con un uso "ragionevole". Per qualche corriere va benissimo. Con molti corrieri conviene un piccolo server proprio con **Photon** solo per l'Emilia-Romagna, da pochi euro al mese, poi si cambia l'indirizzo in `AddressGeocoder.kt`.
- **Percorso**: l'**ordine** delle fermate è calcolato in linea d'aria, che in città funziona bene. Il **tragitto** tra una fermata e l'altra, i km e gli orari invece vengono da GraphHopper, se è collegato (vedi `server/LEGGIMI.md`).
- **Privacy**: nomi e indirizzi restano solo sul telefono e si cancellano con *Nuovo giro*. Conviene svuotare il giro ogni giorno.
- **Etichette rovinate o storte**: l'app le raddrizza da sola. Se non riesce, ti chiede di confermare l'indirizzo e non lo inventa mai.
