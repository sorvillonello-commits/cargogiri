# Server percorsi GraphHopper per CargoGiri

Calcola i **percorsi reali in cargo bike**: strade percorribili, sensi unici, ciclabili, niente scale né sterrati.
È **gratuito**: GraphHopper è open source e la mappa è OpenStreetMap. Paghi solo il server su cui gira.

## Cosa serve
- Un piccolo server Linux con **Docker**, 2 CPU e **4 GB di RAM** (es. una VPS Hetzner, OVH o Aruba da pochi euro al mese).
  Va bene anche un vecchio PC o un Raspberry Pi 5 da 8 GB sempre acceso.
- Circa 5 GB di disco.

## Avvio (una volta sola)
```sh
cd server
docker compose up -d --build
docker compose logs -f        # attendi la scritta "Started Server" (5-15 minuti la prima volta)
```
La prima volta il server scarica la mappa del Nord-Est da Geofabrik, ritaglia la zona di Bologna e prepara i percorsi.

**Prova** da browser (sostituisci IP con l'indirizzo del server):
```
http://IP:8989/route?point=44.4949,11.3426&point=44.5075,11.3510&profile=cargo_bike&points_encoded=false
```
Se vedi un testo con `"distance"` e `"time"`, funziona.

## Nell'app
⚙ Impostazioni → *Percorsi in bici con GraphHopper*:
- **Indirizzo**: `http://IP:8989`
- **Chiave**: vuota
- **Profilo**: `cargo_bike`

Poi premi **Ottimizza**: l'app mette in ordine le fermate, disegna il percorso vero sulla mappa e mostra km, minuti in bici e l'orario stimato di arrivo a ogni fermata.

## Personalizzare
- **Zona di lavoro**: in `docker-compose.yml` cambia `BBOX` (ovest,sud,est,nord), poi lancia `./aggiorna-mappa.sh`.
- **Comportamento cargo bike**: modifica `graphhopper/custom_models/cargo_bike.json` (es. velocità massima, quanto evitare il pavé), poi `./aggiorna-mappa.sh`.
- **Salite (colli bolognesi)**: in `graphhopper/config.yml` togli il commento a `graph.elevation.provider` e aggiungi `bike_elevation.json` al profilo `cargo_bike`. Poi `./aggiorna-mappa.sh`.
- **Mappa aggiornata**: lancia `./aggiorna-mappa.sh` una volta al mese.

## Sicurezza e https
Il server risponde solo a richieste di percorso e non contiene dati dei clienti: l'app invia soltanto coordinate, mai nomi.
Se hai un dominio, puoi metterci davanti **Caddy** per avere https in automatico:
```
percorsi.tuodominio.it {
    reverse_proxy localhost:8989
}
```
e nell'app usare `https://percorsi.tuodominio.it`.

## In alternativa: servizio online graphhopper.com
Non serve un server: crei un account su graphhopper.com e nell'app metti
indirizzo `https://graphhopper.com/api/1`, la tua chiave e profilo `bike`.
Attenzione: il **piano gratuito è solo per uso non commerciale** e permette 5 punti per richiesta (l'app spezza il giro in tratti da sola).
Per lavoro serve un piano a pagamento. Il profilo cargo bike personalizzato funziona solo sul server proprio.
