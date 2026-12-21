# APRS Navigator

Aplicación Android **nativa y offline** para usar el teléfono como navegador con APRS. Se conecta a un tracker (Bluetooth LE, Bluetooth SPP) o a un digipeater/iGate de la red local, guarda las estaciones que oye y las dibuja sobre un mapa que no necesita internet.

**[⬇ Descargar el APK (Releases)](https://github.com/miguelleonmanzano/APRS/releases)** · Versión 1.3.9 · Android 8.0 o superior

| Mapa | Navegador | Ir a |
|---|---|---|
| ![Mapa centrado en nuestra estación](docs/screenshots/01-mapa.png) | ![Navegador con ruta y flecha de avance](docs/screenshots/02-navegador.png) | ![Ir a una estación](docs/screenshots/03-ir-a.png) |

| Ficha de estación | Lista de nodos | Antigüedad |
|---|---|---|
| ![Ficha con Seguir, Ruta e Ir a](docs/screenshots/04-ficha.png) | ![Lista de nodos](docs/screenshots/05-nodos.png) | ![Filtro de antigüedad](docs/screenshots/06-antiguedad.png) |

| Equipo | Mapas offline | Descarga de una zona |
|---|---|---|
| ![Conexión y GPS del tracker](docs/screenshots/07-equipo.png) | ![Gestor de mapas](docs/screenshots/08-mapas.png) | ![Confirmación de descarga](docs/screenshots/09-descarga.png) |

> Capturas de la versión 1.3.9 en un emulador Android, con la fuente **Demostración** (estaciones simuladas `DEMO`) y una ubicación ficticia.

---

## Funciones

### Mapa

- **Nuestra estación** (la conectada) se dibuja **por encima de todas**, con **resplandor cian**, aunque quede fuera del filtro de antigüedad.
- **Buscador** por indicativo, comentario, rol, provincia o coordenadas (`lat, lon`).
- Marcadores por tipo: tracker (azul, con flecha de rumbo), estación fija, digipeater, iGate y meteo. Cada etiqueta lleva el indicativo y la hora de su última trama.
- **Ficha** al tocar una estación: datos, última trama, **Seguir**, **Ruta** (historial de posiciones) e **Ir a**.
- Botones de zoom, mira (vuelve a nuestra estación) y altavoz (avisos sonoros).
- **Indicadores GPS**: *GPS APRS* (el del tracker) y *GPS móvil* (el del teléfono), en verde si dan posición y en rojo si no, con el número de satélites.

### Reglas de encuadre

| Situación | Vista |
|---|---|
| Por defecto (Mapa) | Centrado en nuestra estación, **1 km** en el lado corto |
| Siguiendo (**Seguir** y **Navegador**) | **1 km** |
| **Ir a** | El mayor zoom en el que caben nuestra estación y el destino (y el teléfono) |

Con cada posición nueva se vuelve a aplicar la regla. Arrastrar el mapa la suspende hasta pulsar la mira.

### Navegador

Pantalla que sigue a nuestra estación: flecha orientada según la última trayectoria, ruta recorrida en la última hora con su sentido de marcha, rumbo, velocidad, altitud y detalle de mapa disponible. No transmite nada.

### Ir a

Distancia en línea recta, rumbo y punto cardinal hasta la última posición conocida del destino, usando el GPS del teléfono. No calcula rutas por calles.

### Equipo

- **Fuentes de datos**:

  | Fuente | Uso |
  |---|---|
  | Bluetooth LE | BLE-KISS (Chirptenna y otros TNC) y canal de eventos NUS; también HM-10 |
  | Bluetooth SPP | Trackers con puerto serie Bluetooth ya emparejados |
  | Red local TCP | Digipeater o iGate que publique TNC2, KISS/AX.25 o NMEA (solo recepción) |
  | Demostración | Estaciones simuladas en Albacete, sin hardware |

- Al elegir un tracker se indican su indicativo y SSID, que se recuerdan por dispositivo. En Chirptenna la app también los aprende del propio equipo.
- **GPS del tracker**: satélites y si ya hay posición para mandar la baliza. Con LoRa APRS Tracker (4.0.2 o posterior) hay que activar `Send GPS NMEA sentences`.
- Reconexión automática, centrado en mi estación, actividad reciente y borrado de datos.
- Servicio en primer plano: sigue recibiendo con la pantalla apagada.

### Nodos

Lista con búsqueda y filtros (Todos, Trackers, Digipeaters, Fijos). Por defecto se muestran las estaciones oídas en las **últimas 6 horas**; se puede cambiar de 1 hora a 7 días.

### Avisos sonoros

| Sonido | Significado |
|---|---|
| Agudo corto | Transmisión de nuestra baliza |
| Agudo largo | Transmisión de la consulta `?APRSP` (pide respuesta) |
| Grave corto | Recepción de cualquier otra estación |
| Grave largo | Respuesta del destino a nuestra consulta `?APRSP` |

### Qué transmite

La app solo escucha, con una excepción: mientras la pantalla **Ir a** está abierta envía por radio la consulta de posición **`?APRSP`** al destino (al entrar y cada 5 minutos), a través del canal NUS del tracker y con ruta `WIDE1-1`. No usa APRS-IS, cuentas ni servidores.

### Mapas offline

- Incluye la **provincia de Albacete** (Callejero del IGN, zoom 7-13).
- Descarga de la zona visible (hasta zoom 14, 16 o 17) o de cualquiera de las 52 provincias, con un máximo de 60.000 teselas por descarga.
- Si falta detalle, amplía la tesela guardada en lugar de dejar huecos.
- Solo se usa internet al pulsar **Descargar**.

---

## Instalación

Descarga `APRS-Navigator-1.3.9.apk` de [Releases](https://github.com/miguelleonmanzano/APRS/releases) y ábrelo en el teléfono (permitiendo instalar apps desconocidas), o usa:

```bash
adb install -r APRS-Navigator-1.3.9.apk
```

SHA-256: `58308749a7157b16440a2ce30f0de5fbf4b7317e58b46390a622eff93793ee93`

Es una compilación *debug*, firmada con la clave de depuración de Android.

---

## Compilación

Requisitos: JDK 17 y Android SDK con plataforma 35. Gradle va incluido (wrapper).

```bash
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest      # 84 pruebas unitarias
./gradlew lintDebug
```

En Windows, `gradlew.bat`. Herramientas auxiliares: `tools/build_albacete_mbtiles.py` (paquete de mapas) y `tools/build_sounds.py` (avisos).

### Estructura del código

```
app/src/main/java/es/aprsnavigator/app/
├── aprs/      # Decodificación: TNC2, KISS/AX.25, NMEA, eventos del tracker, geometría
├── data/      # SQLite, clasificación de nodos, provincias y preferencias
├── map/       # Teselas, descargas y proveedor offline (osmdroid)
├── model/     # Nodo, posición, paquete, estado GPS
├── service/   # Conexión, transportes (BLE, SPP, TCP, demo), sonidos y servicio
└── ui/        # Mapa, Navegador, Ir a, Nodos, Mapas y Equipo
```

---

## Licencia

Código bajo licencia [MIT](../LICENSE). La cartografía incluida (`albacete.mbtiles`) y las capturas de mapa son © Instituto Geográfico Nacional de España (CC BY 4.0) y no quedan cubiertas por la licencia MIT. osmdroid se distribuye bajo Apache 2.0.
