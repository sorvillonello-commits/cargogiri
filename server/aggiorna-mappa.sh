#!/bin/sh
# Scarica la mappa OpenStreetMap aggiornata e ricalcola i percorsi.
# Da lanciare ogni tanto (es. una volta al mese) o dopo aver cambiato cargo_bike.json o la zona.
set -e
cd "$(dirname "$0")"
docker compose run --rm --entrypoint sh graphhopper -c "rm -rf /data/zona.osm.pbf /data/graph-cache"
docker compose up -d --build
echo "Fatto: il server sta ripreparando i percorsi. Controlla con: docker compose logs -f"
