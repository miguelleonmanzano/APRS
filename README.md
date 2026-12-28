# APRS Navigator

Aplicación Android **nativa y offline** para usar el teléfono como navegador con APRS. Se conecta a un tracker (Bluetooth LE, Bluetooth SPP) o a un digipeater/iGate de la red local, guarda las estaciones que oye y las dibuja sobre un mapa que no necesita internet.

**[⬇ Descargar APRS Navigator 1.13.0 (APK)](https://github.com/miguelleonmanzano/APRS/releases/latest/download/APRS-Navigator-1.13.0.apk)** · Android 8.0 o superior

| Mapa | Navegar | Rastreo |
|---|---|---|
| ![Mapa centrado en nuestra estación](docs/screenshots/01-mapa.png) | ![Navegar con ruta y flecha de avance](docs/screenshots/02-navegar.png) | ![Rastreo hasta un punto con la ruta recorrida](docs/screenshots/03-ir-a.png) |

| Chincheta | Ficha de estación | Menú ☰ |
|---|---|---|
| ![Chincheta con el botón Rastreo](docs/screenshots/04-chincheta.png) | ![Ficha con Seguir, Ruta e Rastreo](docs/screenshots/05-ficha.png) | ![Tráfico, Mapas y Configuración](docs/screenshots/06-menu.png) |

| Tráfico | Mensajes | Configuración |
|---|---|---|
| ![Lista de estaciones](docs/screenshots/07-trafico.png) | ![Conversación](docs/screenshots/08-mensajes.png) | ![Conexión y GPS del tracker](docs/screenshots/09-configuracion.png) |

| Mapas offline |
|---|
| ![Gestor de mapas](docs/screenshots/10-mapas.png) |

> Capturas de la versión 1.10.1 en un emulador Android, con tráfico simulado (la antigua fuente de demostración, ya retirada) y una ubicación ficticia.

---

## Funciones

### Mapa

- **Nuestra estación** (la conectada) se dibuja **por encima de todas**, con **resplandor cian**, aunque quede fuera del filtro de antigüedad.
- **Menú inferior del mapa**: **Navegar** (nuestro trazado a 1 km), **Rastreo** (desplegable con las últimas 20 estaciones escuchadas, con la hora de última escucha; se puede buscar por indicativo o comentario) y **Mensajes** (con el número de no leídos), y un botón ☰ con **Tráfico**, **Mapas** y **Configuración**. No hay barra de pestañas. Al abrir la app el mapa solo muestra dónde estamos, sin trazado.
- Marcadores por tipo: tracker (azul, con flecha de rumbo), estación fija, digipeater, iGate y meteo. Cada etiqueta lleva el indicativo y la hora de su última trama.
- **Ficha** al tocar una estación: datos, última trama, **Seguir**, **Ruta** (historial de posiciones) e **Rastreo**.
- Botones de zoom, mira (vuelve a nuestra estación) y altavoz (avisos sonoros).
- **Fila de indicadores**, igual en todas las pantallas con mapa (Mapa, Rastreo y Navegador), en este orden: **Bluetooth** con el indicativo de nuestro tracker (verde enlazado, rojo hasta que se conecta; en el Mapa, al tocarlo se abre la **configuración de dispositivos**), **GPS APRS** (el del tracker) y **GPS móvil** (verde si dan posición, rojo si no, con el número de satélites) y la **brújula del teléfono** (verde si funciona, rojo si no hay datos o es imprecisa).
- **Chincheta**: una pulsación larga en el mapa la coloca; su botón **Rastreo** abre la navegación hasta ese punto (sin transmitir nada). Tocar en otro sitio la quita.
- **Rastreo** dibuja además la ruta recorrida (la del tracker; si no la hay, la del teléfono mientras la pantalla está abierta).
- **Conexión**: al abrir la app o pulsar **Conectar** busca el último tracker usado. Si no está, abre la lista de dispositivos Bluetooth LE visibles y **sigue muestreando hasta que se pulse Cancelar**, así que los equipos que se enciendan después aparecen solos. Al **Desconectar** también se muestran.
- **Satélites del GPS APRS**: los da Chirptenna por NUS; los trackers LoRa APRS (CA2RXU) necesitan **Send GPS NMEA sentences** activado en el apartado Bluetooth de su configuración web.

### Reglas de encuadre

| Situación | Vista |
|---|---|
| Por defecto (Mapa), al aparecer estaciones nuevas | **Autozoom**: encuadra todas las estaciones visibles (últimas 24 h) y deja de seguir nuestra estación |
| Por defecto (Mapa), sin estaciones nuevas | Centrado en nuestra estación, **1 km** en el lado corto |
| Siguiendo (**Seguir** y **Navegador**) | **1 km** |
| **Rastreo** | El mayor zoom en el que caben nuestra estación y el destino (y el teléfono) |

El zoom elegido a mano (pellizco, arrastre o botones + / −) detiene el autozoom. Pulsar la mira lo devuelve. Arrastrar el mapa suspende el seguimiento hasta pulsar la mira.

### Navegador

Pantalla que sigue a nuestra estación: flecha orientada según la última trayectoria y ruta recorrida en la última hora con su sentido de marcha. No muestra más información para dejar libre el mapa y no transmite nada.

### Rastreo

Distancia en línea recta, rumbo y punto cardinal hasta la última posición conocida del destino (o hasta una **chincheta** puesta con una pulsación larga en el mapa), usando el GPS del teléfono, y la ruta recorrida hasta el momento. La ficha del destino queda plegada en una línea; tócala para ver coordenadas, comentario, tu posición y el estado de la consulta. No calcula rutas por calles.

La flecha usa la brújula del teléfono (plano o levantado) y señala hacia dónde ir según cómo lo sostienes, con el texto «De frente» o «Gira N° a la derecha/izquierda». La flecha «Tú» del mapa indica hacia dónde miras. Sin sensor, la flecha se refiere al norte.

### Configuración

- **Fuentes de datos**:

  | Fuente | Uso |
  |---|---|
  | Bluetooth LE | BLE-KISS (Chirptenna y otros TNC) y canal de eventos NUS; también HM-10 |
  | Bluetooth SPP | Trackers con puerto serie Bluetooth ya emparejados |
  | Red local TCP | Digipeater o iGate que publique TNC2, KISS/AX.25 o NMEA (solo recepción) |

- Al elegir un tracker se indican su indicativo y SSID, que se recuerdan por dispositivo. En Chirptenna la app también los aprende del propio equipo.
- **Al abrir la app**: si el equipo de siempre está a la vista y es el único candidato, conecta solo y avisa con una barra («Conectando con…», con **Cambiar**). La pantalla de elección solo aparece si hay duda: el equipo no está o hay varios. Puedes marcar **Conectar siempre con este equipo** para no volver a verla; se reabre desde Configuración.
- **Equipos compatibles**: trackers e iGates LoRa APRS (Chirptenna, LoRa APRS, iGate y similares, también por servicio BLE-KISS, Nordic UART o HM-10). **Los nodos Meshtastic quedan fuera** aunque usen el mismo hardware y anuncien Nordic UART.
- **GPS del tracker**: satélites y si ya hay posición para mandar la baliza. Con LoRa APRS Tracker (4.0.2 o posterior) hay que activar `Send GPS NMEA sentences`.
- Reconexión automática, centrado en mi estación, actividad reciente y borrado de datos.
- Servicio en primer plano: sigue recibiendo con la pantalla apagada.

### Tráfico

Dos vistas, con el conmutador **Estaciones / Tramas**:

- **Estaciones**: lista con búsqueda y filtros (Todos, Trackers, Digipeaters, Fijos). Por defecto se muestran las estaciones oídas en las **últimas 24 horas**; se puede cambiar de 1 hora a 30 días.
- **Tramas**: registro en vivo de lo que entra y sale por el equipo, con filtros Enviadas y Recibidas.
  - **TX** (azul): trama transmitida por nuestro equipo. **RX** (gris): trama recibida.
  - En las RX, la señal va en color: **verde** buena, **ámbar** regular, **rojo** mala (mismo criterio que el resto de la app: SNR y RSSI). Sin dato de señal, gris.
  - La **ruta** dice si llegó directa, quién la repitió (marcado con `*`) y la ruta completa declarada. Al tocar una trama se ve la cabecera tal cual pasó por la radio.

### Mensajes

Botón **Mensajes** del menú (y botón «Mensaje» en la ficha de cada estación): conversaciones guardadas en el teléfono, contador de no leídos y aviso en la barra de estado.

- **Enviar** necesita un equipo que pueda transmitir y que la app conozca el indicativo propio. Con un tracker Chirptenna se usa su orden `msg` (el tracker transmite, repite hasta el acuse y acusa él mismo lo que recibe); con cualquier otro tracker LoRa que admita transmisión (BLE-KISS, UART de texto o Bluetooth SPP) la app construye ella la trama, la repite mientras no haya acuse y acusa los mensajes que recibe.
- **Recibir**: se guardan los mensajes dirigidos a nuestro indicativo que entregue cualquier fuente.
- Hasta 67 caracteres ASCII (las tildes y la «ñ» se envían sin ellas).
- Estados: enviando, recibido (acuse), rechazado, sin acuse, sin confirmar (se envió otro antes de llegar el acuse; el tracker solo sigue un envío).

### Avisos sonoros

| Sonido | Significado |
|---|---|
| Agudo corto | Transmisión de nuestra baliza o de un mensaje |
| Agudo largo | Transmisión de la consulta `?APRSP` (pide respuesta) |
| Grave corto | Recepción de cualquier otra estación, incluidos mensajes y sus acuses |
| Grave largo | Respuesta del destino a nuestra consulta `?APRSP` |

### Qué transmite

La app transmite por radio, a través del tracker y con ruta `WIDE1-1`, en estos casos: los mensajes que envíes tú (y el acuse de los que recibas), una baliza de posición al conectar y, mientras la pantalla **Rastreo** está abierta, la consulta de posición **`?APRSP`** al destino (al entrar y cada 5 minutos). No usa APRS-IS para transmitir, ni cuentas ni servidores: si se configura una fuente TCP que resulte ser un servidor APRS-IS, la app entra en modo de solo escucha (`pass -1`).

### Mapas offline

- Incluye la **provincia de Albacete** (Callejero del IGN, zoom 7-13).
- Descarga de la zona visible (hasta zoom 14, 16 o 17) o de cualquiera de las 52 provincias, con un máximo de 60.000 teselas por descarga.
- Si falta detalle, amplía la tesela guardada en lugar de dejar huecos.
- Solo se usa internet al pulsar **Descargar**.

---

## Instalación

Descarga [`APRS-Navigator-1.13.0.apk`](https://github.com/miguelleonmanzano/APRS/releases/latest/download/APRS-Navigator-1.13.0.apk) y ábrelo en el teléfono (permitiendo instalar apps desconocidas), o usa:

```bash
adb install -r APRS-Navigator-1.13.0.apk
```

SHA-256: `d7d23789f0432e89638e83419c45ad650b5cdf667edddb094ba26c56f8acba2d`

Es una compilación *debug*, firmada con la clave de depuración de Android.

---

## Compilación

Requisitos: JDK 17 y Android SDK con plataforma 35. Gradle va incluido (wrapper).

```bash
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest      # 146 pruebas unitarias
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
├── service/   # Conexión, transportes (BLE, SPP, TCP), sonidos y servicio
└── ui/        # Mapa, Navegador, Rastreo, Tráfico, Mensajes, Mapas y Configuración
```

---

## Licencia

Copyright © 2026 Miguel León (miguelleonmanzano). **Todos los derechos reservados.**

Este software **no es de uso libre**: cualquier uso del código, la documentación o la aplicación requiere el **permiso expreso, previo y por escrito** del titular, y el uso comercial queda expresamente prohibido. La APK se publica para que el autor la instale en sus propios equipos y para quien tenga ese permiso; descargarla no concede ningún derecho de uso, copia, modificación ni distribución. Condiciones completas en [LICENSE](LICENSE); para pedir permiso, [github.com/miguelleonmanzano](https://github.com/miguelleonmanzano).

Esto no afecta a los componentes de terceros, que conservan la suya: la cartografía incluida (`albacete.mbtiles`) y las capturas de mapa son © Instituto Geográfico Nacional de España (CC BY 4.0) y osmdroid se distribuye bajo Apache 2.0.
