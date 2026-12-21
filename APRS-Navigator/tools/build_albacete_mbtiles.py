#!/usr/bin/env python3
"""Genera el paquete MBTiles offline por defecto (provincia de Albacete).

Fuente: WMTS del Instituto Geográfico Nacional de España (IGN), capa
IGNBaseTodo (Callejero), matriz GoogleMapsCompatible, imagen JPEG.

Uso:
    python tools/build_albacete_mbtiles.py [salida.mbtiles]

El archivo resultante se copia a app/src/main/assets/maps/albacete.mbtiles.
Incluye las teselas de zoom 7 a 13 que cubren el rectángulo envolvente de la
provincia de Albacete, un entorno de 0,75° a zoom 7-10 para que la vista inicial
no muestre huecos, y las tablas propias de la app (metadata y regions).
"""
from __future__ import annotations

import concurrent.futures
import math
import os
import sqlite3
import sys
import threading
import time
import urllib.error
import urllib.request

# Rectángulo envolvente de la provincia de Albacete (WGS84).
MIN_LAT, MIN_LON, MAX_LAT, MAX_LON = 38.02600, -2.88289, 39.41824, -0.91579
MIN_ZOOM, MAX_ZOOM = 7, 13
REGION_NAME = "Albacete"

# A los zoom bajos la vista inicial abarca más que la provincia. Se incluye un
# entorno de 0,75° alrededor para que el primer encuadre no muestre huecos.
LOW_MIN_ZOOM, LOW_MAX_ZOOM = 7, 10
BUFFER_DEG = 0.75
ENV_MIN_LAT, ENV_MIN_LON = MIN_LAT - BUFFER_DEG, MIN_LON - BUFFER_DEG
ENV_MAX_LAT, ENV_MAX_LON = MAX_LAT + BUFFER_DEG, MAX_LON + BUFFER_DEG
ENV_NAME = "Entorno de Albacete (zooms bajos)"
TILE_URL = (
    "https://www.ign.es/wmts/ign-base?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0"
    "&LAYER=IGNBaseTodo&STYLE=default&TILEMATRIXSET=GoogleMapsCompatible&FORMAT=image/jpeg"
    "&TILEMATRIX={z}&TILEROW={y}&TILECOL={x}"
)
USER_AGENT = "APRSNavigator/1.2 (offline map builder for Android; IGN WMTS Callejero)"
ATTRIBUTION = "© Instituto Geográfico Nacional de España (IGN) · Callejero"
MAP_STYLE = "callejero"
BUNDLE_VERSION = "2"
WORKERS = 6


def lon_to_tile_x(lon: float, z: int) -> int:
    n = 1 << z
    return max(0, min(n - 1, int(math.floor((lon + 180.0) / 360.0 * n))))


def lat_to_tile_y(lat: float, z: int) -> int:
    n = 1 << z
    lat = max(-85.05112878, min(85.05112878, lat))
    rad = math.radians(lat)
    return max(
        0,
        min(
            n - 1,
            int(math.floor((1.0 - math.asinh(math.tan(rad)) / math.pi) / 2.0 * n)),
        ),
    )


def tile_ranges(lat_min: float, lon_min: float, lat_max: float, lon_max: float, z: int):
    x0 = lon_to_tile_x(lon_min, z)
    x1 = lon_to_tile_x(lon_max, z)
    y0 = lat_to_tile_y(lat_max, z)
    y1 = lat_to_tile_y(lat_min, z)
    return x0, x1, y0, y1


def tiles_in_box(lat_min, lon_min, lat_max, lon_max, z_min, z_max):
    out = []
    for z in range(z_min, z_max + 1):
        x0, x1, y0, y1 = tile_ranges(lat_min, lon_min, lat_max, lon_max, z)
        for x in range(x0, x1 + 1):
            for y in range(y0, y1 + 1):
                out.append((z, x, y))
    return out


def all_tiles():
    province = tiles_in_box(MIN_LAT, MIN_LON, MAX_LAT, MAX_LON, MIN_ZOOM, MAX_ZOOM)
    seen = set(province)
    extra = []
    for t in tiles_in_box(ENV_MIN_LAT, ENV_MIN_LON, ENV_MAX_LAT, ENV_MAX_LON, LOW_MIN_ZOOM, LOW_MAX_ZOOM):
        if t not in seen:
            seen.add(t)
            extra.append(t)
    return province + extra


def fetch_tile(tile, retries: int = 4) -> tuple[tuple[int, int, int], bytes]:
    z, x, y = tile
    url = TILE_URL.format(z=z, x=x, y=y)
    last_error = None
    for attempt in range(retries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
            with urllib.request.urlopen(req, timeout=25) as resp:
                data = resp.read()
                ctype = resp.headers.get("Content-Type", "")
                if resp.status == 200 and len(data) > 300 and "image" in ctype:
                    return tile, data
                last_error = f"HTTP {resp.status} {ctype} ({len(data)} bytes)"
        except (urllib.error.URLError, TimeoutError, OSError) as exc:  # noqa: PERF203
            last_error = repr(exc)
        time.sleep(0.4 * (attempt + 1))
    raise RuntimeError(f"No se pudo descargar {z}/{x}/{y}: {last_error}")


def create_schema(db: sqlite3.Connection, expected_tiles: int):
    db.executescript(
        """
        PRAGMA journal_mode = OFF;
        PRAGMA synchronous = OFF;
        CREATE TABLE IF NOT EXISTS metadata (name TEXT, value TEXT);
        CREATE TABLE IF NOT EXISTS tiles (
            zoom_level INTEGER NOT NULL,
            tile_column INTEGER NOT NULL,
            tile_row INTEGER NOT NULL,
            tile_data BLOB NOT NULL,
            PRIMARY KEY (zoom_level, tile_column, tile_row)
        );
        CREATE TABLE IF NOT EXISTS regions (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            name TEXT NOT NULL,
            min_lat REAL NOT NULL,
            min_lon REAL NOT NULL,
            max_lat REAL NOT NULL,
            max_lon REAL NOT NULL,
            min_zoom INTEGER NOT NULL,
            max_zoom INTEGER NOT NULL,
            expected_tiles INTEGER NOT NULL,
            done INTEGER NOT NULL DEFAULT 0,
            bytes INTEGER NOT NULL DEFAULT 0,
            source TEXT NOT NULL DEFAULT 'Incluido',
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL
        );
        DELETE FROM metadata;
        DELETE FROM tiles;
        DELETE FROM regions;
        """
    )
    metadata = {
        "name": "APRS Navigator · IGN Callejero · Albacete",
        "format": "jpg",
        "type": "baselayer",
        "version": "1",
        "bundle_version": BUNDLE_VERSION,
        "map_style": MAP_STYLE,
        "attribution": ATTRIBUTION,
        "description": "Teselas del Callejero del IGN (IGNBaseTodo) para la provincia de Albacete (zoom 7-13) y su entorno (zoom 7-10)",
        "bounds": f"{MIN_LON},{MIN_LAT},{MAX_LON},{MAX_LAT}",
        "minzoom": str(MIN_ZOOM),
        "maxzoom": str(MAX_ZOOM),
    }
    db.executemany("INSERT INTO metadata(name, value) VALUES (?, ?)", metadata.items())
    now = int(time.time())
    province_count = len(tiles_in_box(MIN_LAT, MIN_LON, MAX_LAT, MAX_LON, MIN_ZOOM, MAX_ZOOM))
    env_count = len(tiles_in_box(ENV_MIN_LAT, ENV_MIN_LON, ENV_MAX_LAT, ENV_MAX_LON, LOW_MIN_ZOOM, LOW_MAX_ZOOM))
    db.execute(
        """INSERT INTO regions(name, min_lat, min_lon, max_lat, max_lon, min_zoom, max_zoom,
                               expected_tiles, done, bytes, source, created_at, updated_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, 0, 'Incluido', ?, ?)""",
        (
            REGION_NAME,
            MIN_LAT,
            MIN_LON,
            MAX_LAT,
            MAX_LON,
            MIN_ZOOM,
            MAX_ZOOM,
            province_count,
            now,
            now,
        ),
    )
    db.execute(
        """INSERT INTO regions(name, min_lat, min_lon, max_lat, max_lon, min_zoom, max_zoom,
                               expected_tiles, done, bytes, source, created_at, updated_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, 0, 'Incluido', ?, ?)""",
        (
            ENV_NAME,
            ENV_MIN_LAT,
            ENV_MIN_LON,
            ENV_MAX_LAT,
            ENV_MAX_LON,
            LOW_MIN_ZOOM,
            LOW_MAX_ZOOM,
            env_count,
            now + 1,
            now,
        ),
    )
    db.commit()


def main() -> int:
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    default_out = os.path.join(root, "app", "src", "main", "assets", "maps", "albacete.mbtiles")
    out = sys.argv[1] if len(sys.argv) > 1 else default_out
    os.makedirs(os.path.dirname(os.path.abspath(out)), exist_ok=True)
    tmp = out + ".tmp"
    if os.path.exists(tmp):
        os.remove(tmp)

    tiles = all_tiles()
    total = len(tiles)
    print(f"Teselas a descargar: {total} (zoom {MIN_ZOOM}-{MAX_ZOOM})", flush=True)

    db = sqlite3.connect(tmp)
    create_schema(db, total)

    done = 0
    total_bytes = 0
    failed: list[str] = []
    lock = threading.Lock()
    started = time.time()

    with concurrent.futures.ThreadPoolExecutor(max_workers=WORKERS) as pool:
        futures = [pool.submit(fetch_tile, t) for t in tiles]
        for fut in concurrent.futures.as_completed(futures):
            try:
                (z, x, y), data = fut.result()
            except Exception as exc:  # noqa: BLE001
                failed.append(str(exc))
                print("ERROR:", exc, flush=True)
                continue
            row = (1 << z) - 1 - y  # MBTiles usa esquema TMS
            with lock:
                db.execute(
                    "INSERT OR REPLACE INTO tiles(zoom_level, tile_column, tile_row, tile_data) VALUES (?, ?, ?, ?)",
                    (z, x, row, sqlite3.Binary(data)),
                )
                done += 1
                total_bytes += len(data)
                if done % 100 == 0 or done == total:
                    db.commit()
                    elapsed = time.time() - started
                    print(
                        f"{done}/{total} teselas · {total_bytes / 1048576:.1f} MB · {elapsed:.0f} s",
                        flush=True,
                    )

    if failed:
        print(f"Fallaron {len(failed)} teselas; no se genera el archivo final.", flush=True)
        db.close()
        return 1

    now = int(time.time())
    db.execute("UPDATE regions SET bytes = ?, updated_at = ? WHERE name = ?", (total_bytes, now, REGION_NAME))
    db.commit()
    db.execute("VACUUM")
    db.commit()
    db.close()
    os.replace(tmp, out)
    size_mb = os.path.getsize(out) / 1048576.0
    print(f"OK: {out} ({size_mb:.1f} MB, {total} teselas, {total_bytes / 1048576:.1f} MB de imágenes)", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
