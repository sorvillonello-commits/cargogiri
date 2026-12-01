#!/bin/sh
# Avvio del server GraphHopper per CargoGiri.
# La prima volta scarica la mappa OpenStreetMap, ritaglia la zona di lavoro e prepara i percorsi (pochi minuti).
set -e

PBF_URL="${PBF_URL:-https://download.geofabrik.de/europe/italy/nord-est-latest.osm.pbf}"
# zona di lavoro: ovest,sud,est,nord (default: Bologna e prima cintura)
BBOX="${BBOX:-11.10,44.38,11.55,44.62}"

if [ ! -f /data/zona.osm.pbf ]; then
  echo ">> Scarico la mappa OpenStreetMap da $PBF_URL"
  curl -fL -o /data/regione.osm.pbf "$PBF_URL"
  echo ">> Ritaglio la zona $BBOX"
  osmium extract -b "$BBOX" /data/regione.osm.pbf -o /data/zona.osm.pbf --overwrite
  rm -f /data/regione.osm.pbf
  rm -rf /data/graph-cache
fi

echo ">> Avvio GraphHopper (la prima volta prepara i percorsi, attendi 'Started Server')"
exec java ${JAVA_OPTS:--Xmx1500m -Xms500m} -jar /app/graphhopper-web.jar server /config/config.yml
