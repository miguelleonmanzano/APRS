# APRS Navigator

Aplicación Android **nativa y offline** para usar el teléfono como navegador GPS con APRS. No necesita internet para funcionar: se conecta únicamente a un tracker APRS (Bluetooth SPP, Bluetooth LE o red local TCP) o a un digipeater/iGate que exponga el flujo de datos, descubre los nodos que recibe, los guarda en una base de datos local y los dibuja en un mapa offline.

La interfaz sigue el esquema de un navegador convencional: mapa a pantalla completa, buscador superior, controles de zoom, tarjeta inferior con la información del nodo seleccionado y cuatro pestañas: **Mapa**, **Nodos**, **Mapas** y **Equipo**.

| Mapa inicial (Albacete offline) | Demostración APRS | Nodo seleccionado |
|---|---|---|
| ![Mapa inicial](docs/screenshots/01-mapa-inicial.png) | ![Mapa con demostración](docs/screenshots/02-mapa-demo.png) | ![Nodo seleccionado](docs/screenshots/03-mapa-nodo-seleccionado.png) |

| Tracker en seguimiento | Nodos descubiertos | Conexión |
|---|---|---|
| ![Tracker y ruta](docs/screenshots/04-mapa-tracker.png) | ![Lista de nodos](docs/screenshots/05-nodos.png) | ![Conexión APRS](docs/screenshots/06-equipo.png) |

| Mapas offline | Provincia y detalle | Mapa urbano offline |
|---|---|---|
| ![Mapas offline](docs/screenshots/07-mapas.png) | ![Diálogo de provincia](docs/screenshots/07-dialogo-provincia.png) | ![Zoom 15 offline](docs/screenshots/09-mapa-ciudad-zoom15.png) |

| Menú de antigüedad | Nodos con hora de última trama | |
|---|---|---|
| ![Menú de antigüedad](docs/screenshots/13-menu-antiguedad.png) | ![Nodos con hora](docs/screenshots/15-nodos-hora.png) | |

| Botón Navegador en el mapa | Navegador: ruta y flecha de avance | Navegador sin nodo propio |
|---|---|---|
| ![Botón Navegador](docs/screenshots/16-mapa-boton-navegador.png) | ![Navegador](docs/screenshots/17-navegador-ruta-y-flecha.png) | ![Navegador sin nodo](docs/screenshots/18-navegador-sin-nodo.png) |

> Las capturas 01–11 se tomaron con el estilo topográfico MTN de versiones anteriores; desde la 1.2.0 el mapa es el **Callejero del IGN** (véanse las capturas 12 y 14, ya con el estilo nuevo). Las capturas 16–18 son de la 1.3.4: la 16 en el **S21+ con el Chirptenna conectado** y las 17–18 en el emulador Android 15 con la fuente de demostración.

---

## 1. Qué incluye

- **Conexión manual al abrir la app**: mientras no haya un tracker guardado, al abrir la app no se conecta a nada: abre la pestaña **Equipo**, pide los permisos de Bluetooth que falten y muestra la lista de dispositivos BLE para que elijas el tuyo. Al tocar un dispositivo se piden su **indicativo** (sin SSID) y su **SSID**, se guardan por dirección Bluetooth y la app conecta con ese tracker. Si ya hay un tracker guardado, al reabrir se conecta solo a ese equipo (nunca busca ni elige otro por su cuenta); para cambiar o añadir otro se usa **Buscar dispositivos BLE** en **Equipo**. La búsqueda y la conexión solo se inician con la app en primer plano: no hay arranque automático al encender el teléfono ni conexión desde segundo plano; una vez conectada, la app puede quedar en segundo plano con su servicio en primer plano.
- **Recepción pasiva (salvo la consulta de «Ir a»)**: la app solo escucha y no usa cuentas ni servidores en la nube. La única transmisión por radio es la consulta APRS `?APRSP` que se envía al nodo destino cada 5 minutos mientras la pantalla **Ir a** está activa, a través del tracker (Chirptenna, canal NUS). Al salir de **Ir a** se detiene; en el resto de pantallas no se transmite nada por radio. Por el canal NUS local (Bluetooth) solo se pide el estado del firmware al conectar y cada 10 s (ver **Indicadores GPS**).
  - **Indicativo propio**: al configurar un tracker puedes introducir su indicativo y SSID; se guardan por dirección Bluetooth (`own_call_<MAC>`, origen `manual`) y ese valor tiene prioridad sobre el aprendizaje automático. Si no se indica, en equipos Chirptenna por BLE la app lo aprende del evento `status` del firmware (lo pide al conectar y cada 10 s mientras dura la conexión), de los `evt=tx` que el tracker **origina** (balizas, mensajes, acks), del nombre Bluetooth que anuncia y de las cadenas GATT; las repeticiones de digipeater anunciadas por ese mismo canal (`kind=digi` o ruta con `*`) llevan el indicativo de otra estación y no lo modifican. El valor activo se guarda en `tracker_callsign` y es el nodo que sigue el **Navegador**.
- **Indicadores de funcionamiento del GPS**: a la derecha de la tarjeta **Navegador** del mapa hay dos chips compactos, **GPS APRS** y **GPS móvil**, cada uno con un símbolo GPS y el número de satélites dentro, en **verde** si ese GPS está dando posición y en **rojo** si no:
  - **GPS APRS** (GPS del tracker, el que da la posición de nuestro nodo): en trackers con canal NUS (Chirptenna) la app usa el evento `status` que pide al conectar y cada 10 s: verde si `gps.fix` está activo y, en ese caso, muestra los satélites de la fijación (`gps.sats`); en rojo muestra los satélites que ve el módulo aunque aún no tenga fijación. En trackers que solo hablan **BLE-KISS** (como `LoRaTracker5`), SPP o TCP el firmware no informa de satélites: el chip se pone verde mientras la app recibe balizas con posición de nuestro propio indicativo (o hay una posición propia guardada hace menos de 20 min) y muestra «–» dentro del símbolo; en rojo también muestra «–». Tocarlo abre **Equipo**.
  - **GPS móvil** (GNSS del teléfono, con `LocationManager` y `GnssStatus` solo mientras el mapa está visible): verde con una posición GPS de menos de 15 s y el número de satélites usados en la fijación; en rojo, sin posición reciente, muestra los satélites a la vista (0 si no hay permiso o la ubicación está desactivada). Al tocarlo pide el permiso de ubicación precisa, abre los ajustes si la ubicación está desactivada o muestra el estado; si el permiso se deniega, guía a los ajustes de la app.
- **Fuentes de datos**:
  - **Bluetooth SPP (RFCOMM)**: trackers APRS que exponen un puerto serie Bluetooth, el caso más habitual en trackers LoRa APRS.
  - **Bluetooth LE**: **BLE-KISS** (servicio `00000001-ba2a-46c9-ae49-01b0961f68bb`, RX `00000003-…`), el que usan los trackers **Chirptenna APRS**, PocketPacket o aprs.fi; tiene prioridad sobre el resto. En equipos Chirptenna la app se suscribe además a su canal NUS: lo usa **en lectura** para recibir los eventos JSON (`evt=rx`, `evt=tx`, `evt=status`, avisos del firmware) y no perder las tramas que el conversor AX.25 del tracker descarta (por ejemplo, rutas con SSID mayor que 15 como `EA5KGJ-17`); escribe en él el estado `{"cmd":"status"}` al conectar y cada 10 s (de ahí salen el indicativo y el GPS del tracker) y, **solo durante «Ir a»**, la consulta `?APRSP`. Si no hay BLE-KISS, usa Nordic UART Service (NUS), HM-10 (FFE0/FFE1) o cualquier característica BLE notificable.
  - **Red local TCP**: para alimentarse de un digipeater o iGate que publique el flujo APRS por TCP (texto TNC2, KISS/AX.25 o NMEA). Solo recepción.
  - **Demostración**: genera tráfico simulado en Albacete (estaciones, digipeaters, iGate y trackers) para probar la app sin hardware ni internet. Los nodos se marcan como `DEMO`.
- **Formatos decodificados**:
  - APRS de texto TNC2 (`SRC>DEST,RUTA:info`), con posiciones **sin comprimir** y **comprimidas (base-91)**, rumbo/velocidad (`ddd/ddd`), altitud (`/A=`) y comentario.
  - Paquetes de **terceros** (`}SRC>...`), mensajes y estados.
  - **KISS + AX.25 UI** (detección automática del flujo binario, con desescapado `0xDB`).
  - **NMEA 0183** (`$GPRMC` y `$GPGGA`, con verificación de checksum).
  - Detección automática del modo del flujo (texto / KISS) al empezar a recibir.
- **Base de datos local SQLite** (`aprs_nodes.db`):
  - Tabla `nodes`: indicativo, primera/última vez, posición, símbolo, comentario, rumbo, velocidad, altitud, número de paquetes, rol estimado, ruta y origen (`live`/`demo`).
  - Tabla `positions`: historial de posiciones por nodo (hasta 1.000 puntos por nodo) para dibujar la ruta.
  - Tabla `packets`: últimos 400 paquetes recibidos.
- **Clasificación de nodos**: tracker, estación fija, digipeater, iGate, meteo o sin clasificar; se basa en el SSID, el símbolo, el comentario, el movimiento real y los digipeaters usados en la ruta.
- **Mapa offline** con osmdroid y una base de teselas propia (MBTiles/SQLite). El mapa **nunca** descarga teselas al navegar: si una zona no está guardada, muestra una tesela de aviso. Cuando falta la tesela de un zoom pero sí existe una **madre** guardada (como máximo cinco niveles por debajo), se **recorta y amplía** esa madre: acercarse más allá del detalle descargado muestra el mapa borroso pero continuo en lugar de un mosaico de avisos.
- **Buscador** por indicativo, comentario, rol, provincia o coordenadas (`lat, lon`).
- **Ir a (navegación offline)**: al seleccionar un nodo, el botón **Ir a** abre una pantalla tipo navegador con mapa offline, flecha de rumbo, **dirección (rumbo y punto cardinal)** y **distancia en línea recta** hasta la última posición conocida del nodo. Usa el GPS del teléfono (sin internet) para la posición actual y se actualiza en vivo cuando el nodo emite una nueva posición. Si no hay fijación GPS muestra «Buscando señal GPS…»; el destino se sigue mostrando en el mapa.
- **Navegador (nuestro nodo)**: el botón **Navegador**, siempre visible arriba a la izquierda en la pantalla del mapa (debajo del buscador muestra el indicativo propio), abre una pantalla que sigue a **nuestro nodo** —el tracker configurado en el teléfono, `EA5KGJ-7` en nuestras pruebas; si la app aún no ha aprendido el indicativo, usa el tracker con posición más reciente y lo avisa—. En ella el nodo aparece **centrado**, con **su ruta dibujada** (los puntos de la última hora, con chevrones del sentido de marcha y punto de inicio) y con una **flecha orientada en la dirección de avance calculada con la última trayectoria** (el rumbo del paquete APRS solo se usa de relleno cuando todavía no hay desplazamiento). El encuadre se ajusta al zoom que hace falta para ver **≈1 km** en el lado corto del mapa (zoom ≈17,0 en 1080 px) y la tarjeta inferior indica rumbo, velocidad, coordenadas, recorrido, anchura real de la vista y el detalle offline guardado en la zona. **No se transmite nada desde esta pantalla**: las consultas `?APRSP` siguen siendo exclusivas de «Ir a».
- **Hora de la última trama**: las etiquetas del mapa y la lista de nodos muestran debajo del indicativo la hora de la última trama recibida (`HH:mm`, `ayer HH:mm` o `dd/MM HH:mm`).
- **Filtro temporal de nodos**: por defecto solo se muestran los nodos vistos en las **últimas 6 horas**. El menú **⋮** (en Mapa y en Nodos) permite elegir 1, 3, 6, 12, 24, 48 horas o 7 días. Los nodos fuera de la ventana no se dibujan ni cuentan, pero se conservan en la base por si se amplía el intervalo.
- **Avisos sonoros tipo sonar/radar (ping + ecos)**: cuatro sonidos, con dos timbres y dos duraciones muy diferenciadas (los cortos duran 0,28 s y los largos 1,08 s, casi cuatro veces más, con una cola de ecos más larga):
  - **Transmisiones del tracker** (timbre agudo tipo *ping*, 1568 Hz):
    - baliza periódica (`evt=tx`, `kind=beacon`) → **ping corto con eco** (`tx_ping_short.wav`, 0,28 s);
    - solicitud de posición `?APRSP` (`evt=tx`, `kind=msg`, texto `?APRSP`) → **ping largo con cola de ecos** (`tx_ping_long.wav`, 1,08 s).
  - **Recepciones** (tono más grave, 659 Hz):
    - cualquier otra trama recibida (posiciones y mensajes de otras estaciones, tramas repetidas por digis, etc.) → **tono grave corto con eco** (`rx_low_short.wav`, 0,28 s);
    - **respuesta del destino a nuestra consulta `?APRSP`** mientras la consulta está pendiente: su **ACK/REJ** (acuse de recibo del mensaje `?APRSP`), una posición suya o un mensaje de respuesta → **tono grave largo con cola de ecos** (`rx_low_long.wav`, 1,08 s). Si la trama del ACK no llega por BLE (a veces el evento `evt=rx` se pierde), se usa como respaldo el aviso del firmware `Acuse (ack) de <indicativo> {id}` (`evt=log`), que dispara el mismo tono; ambos avisos se deduplican para no sonar dos veces.
  - Otras transmisiones del tracker (ACK, digi, telemetría, mensajes normales) no suenan. Los WAV se generan con `tools/build_sounds.py` y se cargan con SoundPool; se activan/desactivan con el icono de altavoz del mapa (activado por defecto, estado guardado en preferencias).
- **Servicio en primer plano** para seguir recibiendo paquetes con la pantalla apagada, con notificación de estado y acción para desconectar.
- **Mapas**:
  - Paquete incluido de la **provincia de Albacete** (zoom 7-13) y su entorno a zoom bajo (7-10) para que el encuadre inicial no tenga huecos: **2.720 teselas del Callejero del IGN, 25,1 MiB de archivo (≈23,1 MiB de imágenes)**. El estilo es el **Callejero del IGN** (`IGNBaseTodo`), claro y limpio, tipo Google Maps; sustituye al antiguo mapa topográfico MTN.
  - Descarga bajo demanda de la **zona visible** del mapa con el detalle máximo que elija el usuario (hasta z14, z16 o z17).
  - Descarga de cualquiera de las **52 provincias españolas** con cuatro niveles de detalle (hasta z14, z15, z16 o z17).
  - Límite de seguridad de **60.000 teselas por descarga** y avisos para descargas grandes.
  - Las descargas se reanudan (se saltan las teselas ya guardadas) y las zonas de usuario se pueden borrar liberando solo las teselas que ninguna otra zona necesita.

---

## 2. Instalación

APK listo para instalar en [Releases](https://github.com/miguelleonmanzano/APRS/releases) (firmado con la clave de depuración de Android, instalable por `adb` o copiándolo al teléfono):

```
APRS-Navigator-1.3.9.apk
Tamaño: 33.634.991 bytes (32,1 MiB)
SHA-256: 58308749a7157b16440a2ce30f0de5fbf4b7317e58b46390a622eff93793ee93
Paquete: es.aprsnavigator.app
Versión: 1.3.9 (versionCode 20)
Android mínimo: 8.0 (API 26) · Objetivo: Android 15 (API 35)
```

```bash
adb install -r APRS-Navigator-1.3.9.apk
```

También se puede copiar el APK al teléfono y abrirlo desde el gestor de archivos (permitiendo la instalación de aplicaciones desconocidas para esa aplicación).

Al primer arranque la app copia el paquete de Albacete desde sus assets a su almacenamiento interno; **no se descarga nada de internet** para ello. La primera vista muestra ya la provincia de Albacete con el mapa offline.

---

## 3. Uso

### 3.1. Mapa

- **Buscador**: escribe un indicativo (`EA5DEMO-7`), un lugar (`Albacete`, `Alcaraz`) o coordenadas (`38.9943, -1.8587`). Las coincidencias exactas de indicativo aparecen primero. Al tocar una sugerencia se encuadra o selecciona.
- **Marcadores**:
  - Azul con flecha (o punto): **tracker**; la flecha indica el rumbo.
  - Cuadrado azul pizarra: **estación fija**.
  - Triángulo naranja: **digipeater**.
  - Rombo morado: **iGate**.
  - Círculo cian: **meteo**.
  - Los nodos descubiertos solo por aparecer en la ruta de otro paquete se guardan como digipeaters sin posición.
- **Selección**: toca un marcador o su etiqueta. La tarjeta inferior muestra indicativo, rol, coordenadas, última recepción, paquetes, rumbo/velocidad/altitud y comentario.
  - **Seguir**: mantiene el mapa centrado en ese nodo cuando se mueve. Si arrastras el mapa se pausa el seguimiento.
  - **Ruta**: dibuja el historial de posiciones del nodo.
  - **Ir a**: abre la pantalla de navegación offline hacia la última posición del nodo (ver 3.5).
  - La **X** cierra la ficha y vuelve al estado de conexión.
- **Etiquetas**: cada nodo muestra su indicativo y, debajo, la hora de su última trama (`13:46`; `ayer 23:50` si es del día anterior).
- **Navegador**: tarjeta con el icono de flecha bajo el buscador, arriba a la izquierda. Abre la pantalla que sigue a nuestro nodo con su ruta y la flecha de avance (ver 3.6). Debajo del título muestra el indicativo propio aprendido (`EA5KGJ-7`) o «sin nodo propio» si la app todavía no lo conoce.
- **Indicadores GPS**: a la derecha de la tarjeta **Navegador** aparecen, uno sobre otro, los chips **GPS APRS** y **GPS móvil**, con el número de satélites dentro del símbolo, en verde si el GPS da posición y en rojo si no. **GPS APRS** refleja el GPS del tracker (ver 1: en BLE-KISS sin canal NUS muestra «–» porque el firmware no informa de satélites; en Chirptenna muestra la fijación y los satélites del evento `status`); tocarlo abre **Equipo**. **GPS móvil** refleja el GNSS del teléfono: en verde, satélites usados en la fijación; en rojo, satélites a la vista (0 sin permiso). Se actualizan cada segundo, solo con el mapa visible; tocar **GPS móvil** pide permiso de ubicación precisa, abre los ajustes de ubicación si está desactivada o muestra el estado.
- **Controles**: `+` / `-` para zoom, botón de mira para centrar y **altavoz** para activar/desactivar los avisos sonoros. Si hay un nodo seleccionado, el botón de centrar centra en él; si no, en **nuestra estación** con 1 km de vista (si aún no se conoce, en el tracker más reciente o en la vista general de Albacete).
- **Reglas de encuadre (todas las pantallas)**:
  - **Nuestra estación** (la conectada por Bluetooth) se dibuja **por encima de todas**, con **resplandor cian**, y se ve aunque quede fuera del filtro de antigüedad.
  - **Por defecto** (Mapa): centrado en nuestra estación, con **1 km** en el lado corto del mapa.
  - **Siguiendo** (botón **Seguir** y **Navegador**): 1 km.
  - **Ir a**: el mayor zoom en el que caben nuestra estación y el destino (y la posición del teléfono).
  - Con cada posición nueva se vuelve a aplicar la regla. Arrastrar el mapa la suspende hasta pulsar la mira.
- **Menú ⋮** del buscador: elige la antigüedad máxima de los nodos visibles (1, 3, **6 por defecto**, 12, 24, 48 horas o 7 días).
- La tarjeta inferior muestra el estado de la conexión y el número de nodos; el botón **Estado** abre la pestaña Equipo.
- La atribución del IGN (`© IGN España · Callejero · Mapa offline`) está siempre visible.

- **1.3.9**: nuestra estación destacada por encima de las demás con resplandor y nuevas reglas de encuadre (arriba). Comprobado en el S21+ en vertical: Mapa, Navegador (`≈ 1000 m · zoom 17,0`) e «Ir a» (sin conexión, para no transmitir).

- **1.3.8**: tarjeta **GPS del tracker** en **Equipo** (satélites y si hay posición para mandar la baliza; con LoRa_APRS_Tracker requiere `Send GPS NMEA sentences`, firmware 4.0.2+). La baliza propia que el tracker reenvía por BLE/SPP (nuestro indicativo, con posición y sin repetidor) suena como transmisión (ping corto) y no como recepción. Con trackers sin canal NUS la app no envía `?APRSP`, así que los dos avisos largos no llegan a sonar.

- **1.3.8, canal NUS**: Chirptenna corta la respuesta `status` hacia los 247 bytes, sin salto de linea; la app lee el bloque `gps` en cuanto llega entero y evita que el resto cortado se trague el evento siguiente. Ademas pide MTU 247 al conectar.

### 3.2. Equipo (conexión APRS)

- **Al abrir la app sin tracker guardado** no se conecta a nada: se abre esta pestaña (**Equipo**), se piden los permisos de Bluetooth necesarios (y, al conectar, el de notificaciones en Android 13+) y se lanza el escaneo BLE con la lista de dispositivos:
  - al tocar un dispositivo se abre **Configurar tracker**, donde se introduce el **indicativo** (sin SSID) y el **SSID**; al pulsar **Aceptar** se guardan por dirección Bluetooth (`ble_mac`, `ble_name`, `own_call_<MAC>`, `tracker_ssid_<MAC>`), se selecciona la fuente Bluetooth LE y se conecta a ese equipo;
  - si el Bluetooth está apagado, se ofrece activarlo; si se cancela o se deniega el permiso, no se insiste hasta la próxima apertura;
  - la base de nodos empieza vacía: solo aparecen los nodos que reciba el tracker elegido.
- **Con un tracker ya guardado**, al reabrir la app se conecta automáticamente a ese mismo equipo, sin escanear ni elegir otro. Si se pulsa **Desconectar** mientras sigue en la app, no se reconecta solo hasta la próxima apertura. Al salir de la app (inicio, cambio de app, pantalla apagada) la conexión y el servicio en primer plano continúan.
- **Cambiar de tracker o añadir otro**: pulsa **Buscar dispositivos BLE**, elige el dispositivo de la lista e introduce su indicativo y SSID (los campos se rellenan con lo guardado para ese MAC si ya existía). El indicativo introducido manualmente tiene prioridad sobre el que pudiera aprender del tracker.
- También se puede conectar manualmente desde esta pestaña:

1. Elige la fuente en **Fuente de datos**.
2. Pulsa **Conectar**. La app pedirá los permisos necesarios (Bluetooth y, en Android 13+, notificaciones) y, si el Bluetooth está apagado, ofrecerá activarlo.

| Fuente | Qué hace | Notas |
|---|---|---|
| **Bluetooth SPP** | Empareja primero el tracker en los Ajustes de Bluetooth de Android; vuelve a la app y selecciónalo en el desplegable. | Usa RFCOMM con el UUID SPP estándar; si falla el socket seguro prueba el inseguro. |
| **Bluetooth LE** | Pulsa **Buscar dispositivos BLE**, elige el tracker e introduce su indicativo y SSID. | Prioriza **BLE-KISS** (`00000001-…`, RX `00000003-…`), que entrega las tramas APRS como KISS/AX.25 (Chirptenna APRS y otros TNC BLE-KISS). En Chirptenna activa además el canal NUS de eventos en modo lectura: los avisos `evt=rx` traen la trama TNC2 completa aunque el firmware no pueda convertirla a AX.25 (p. ej. SSID 17 en la ruta). Si el equipo no ofrece BLE-KISS, usa NUS (`6E400001-…` / TX `6E400003-…`), HM-10 (`FFE0`/`FFE1`) o una característica notificable genérica. La app solo escribe en el canal NUS de control para pedir el estado del tracker (su indicativo propio) y para enviar la consulta `?APRSP` mientras la pantalla «Ir a» está activa, siempre como trama RF con ruta `WIDE1-1`: la app y el tracker nunca usan TCP-IP ni internet; si un iGate que la oye decide repetirla por APRS-IS/TCP-IP, es cosa suya. |
| **Red local TCP** | Escribe la IP/nombre y el puerto del digipeater o iGate. | El dispositivo debe emitir el flujo APRS directamente (texto TNC2, KISS/AX.25 o NMEA). No se envía login ni datos. |
| **Demostración** | Genera 12 nodos simulados alrededor de Albacete. | No usa Bluetooth, red ni hardware. Ideal para probar la app. |

- **Reconectar automáticamente**: si la conexión se corta, reintenta cada 3 segundos y mantiene el servicio en primer plano.
- **Centrar el mapa en mi estación** (activado por defecto): si no hay nodo seleccionado, el mapa sigue a nuestra estación (o, mientras no se conozca, al tracker con posición más reciente) con vista de 1 km. Arrastrar el mapa lo pausa; el botón de centrar lo reactiva.
- **Actividad reciente**: últimas líneas del registro (conexión, errores y paquetes RX).
- **Datos**: borrar nodos de demostración o toda la base de nodos e historial.

Mientras hay una conexión activa se muestra una notificación permanente con el estado, el número de nodos y una acción **Desconectar**. En la tarjeta de estado el botón cambia a **Desconectar**.

### 3.3. Nodos

Lista de los nodos vistos dentro de la ventana temporal activa (6 horas por defecto; se cambia con el menú **⋮** de la cabecera), con búsqueda por texto y filtros **Todos / Trackers / Digipeaters / Fijos**. Cada fila muestra, debajo del indicativo, **la hora de la última trama**, además del rol, el comentario, las coordenadas (o «Sin posición»), el tiempo transcurrido, la velocidad si procede y el número de paquetes. Al tocar un nodo se abre en el mapa.

### 3.4. Mapas offline

- **Almacenamiento**: muestra el espacio ocupado, el número de teselas y de zonas.
- **Zona visible del mapa**: guarda el encuadre actual entre `zoom_actual − 2` (mínimo 7) y el detalle máximo elegido (`Hasta z14`, `Hasta z16` o `Hasta z17`). El botón se desactiva si la zona supera las 60.000 teselas; en ese caso hay que ampliar el mapa (por ejemplo, a una ciudad) o bajar el detalle.
- **Zonas guardadas**: lista de zonas de usuario (incluidas las descargas de provincias y zonas visibles) con su rango de zoom, tamaño y botón para borrarlas. La provincia de Albacete incluida nunca se borra.
- **Provincias de España**: las 52 provincias. Al tocar una se abre un diálogo con:
  - Básico (hasta z14), Detalle (hasta z15), Calles (hasta z16) o Máximo (hasta z17);
  - estimación de teselas y tamaño;
  - aviso si es una descarga grande y botón **Descargar** desactivado si supera el máximo permitido.

Durante la descarga se muestra una tarjeta con barra de progreso, teselas descargadas/total, porcentaje y tamaño, con botón **Cancelar**. Si se cancela o falla alguna tesela, al volver a descargar la misma zona se reanudan solo las que faltan. Las zonas descargadas se pueden borrar; al hacerlo se eliminan las teselas que no cubre ninguna otra zona (el paquete de Albacete y las zonas solapadas se conservan).

**Cuándo se usa internet**: únicamente al pulsar **Descargar** en el gestor de mapas (peticiones HTTPS al WMTS del IGN). La recepción APRS, el mapa, los nodos y el historial funcionan sin conexión. La fuente TCP usa la red local configurada por el usuario.

**Cartografía**: capa **Callejero** del Instituto Geográfico Nacional de España (`IGNBaseTodo`, imagen JPEG) mediante su servicio WMTS público (`https://www.ign.es/wmts/ign-base`, matriz `GoogleMapsCompatible`), con la atribución `© Instituto Geográfico Nacional de España (IGN) · Callejero`. Es un estilo claro y limpio (fondo blanco/gris suave, carreteras amarillas y naranjas, bloques grises, zonas verdes y nombres de calles y barrios desde zoom 16), más adecuado para navegar que el antiguo MTN topográfico. El paquete de Albacete se genera con `tools/build_albacete_mbtiles.py` a partir de ese servicio. Si se va a redistribuir la app o hacer un uso intensivo de descargas, conviene revisar las condiciones de uso del servicio WMTS del IGN.

### 3.5. Ir a (navegación offline)

Al pulsar un nodo en el mapa y después **Ir a** se abre una pantalla a pantalla completa parecida a un navegador:

- **Tarjeta superior**: flecha orientada al rumbo, distancia en línea recta (m, km), texto de dirección (`Rumbo 314° NO · en línea recta`) y el destino con la hora de su última trama.
- **Mapa offline**: origen (punto azul con flecha de rumbo del GPS del teléfono, etiquetado «Tú»), destino (marcador con indicativo y hora de última trama) y línea discontinua de rumbo entre ambos. Usa las mismas teselas offline; si la zona no está descargada, muestra el aviso «Sin mapa offline».
- **Tarjeta inferior**: indicativo, rol, coordenadas, última trama, comentario del nodo, estado de la ubicación del teléfono (`Tu ubicación: … ±5 m`, «Buscando señal GPS…» o permiso pendiente) y estado de la consulta de posición (`?APRSP` enviada con hora o fallida).
- **Actualización en vivo**: la distancia y el rumbo cambian con cada nueva posición del teléfono y cada nueva trama del nodo (se usa siempre su última posición conocida). El mapa se reencuadra con cada posición nueva. Arrastrar el mapa o usar `+` / `-` desactiva el reencuadre automático; el botón de centrar lo recupera.
- **Encuadre**: nuestra estación, el destino y el teléfono se muestran lo más grandes posible en la parte del mapa que dejan libre las tarjetas (`TileMath.fitBounds`), con un máximo de 5 niveles de ampliación sobre el detalle offline guardado.
- **Permisos**: la primera vez que se abre pide permiso de ubicación (`ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION`). El GPS del teléfono funciona sin internet.
- **Importante**: la distancia y el rumbo son **en línea recta** (no hay cálculo de ruta por calles offline); no se muestra una dirección postal, sino rumbo y punto cardinal.
- **Consulta automática de posición (`?APRSP`)**: mientras la pantalla **Ir a** está abierta y en primer plano, la app envía al indicativo destino la consulta APRS estándar de posición **`?APRSP`** (petición dirigida; el receptor responde con su posición). Se envía una consulta al entrar y luego **cada 5 minutos**; al salir de la pantalla (botón atrás, cambio de app, bloqueo) el ciclo se cancela y no se envía nada más. Si se vuelve a entrar en menos de 30 segundos no se duplica la consulta, se mantiene el ciclo. La respuesta llega por radio al tracker, se decodifica y actualiza la posición del destino, la distancia y el rumbo.
  - **Siempre por RF desde nuestra estación; la app nunca usa TCP-IP ni internet**: la consulta se envía con el comando `raw` del canal NUS del Chirptenna como trama APRS completa, por ejemplo `EA5KGJ-7>APZCHT,WIDE1-1::EA5HIR-10:?APRSP{12}`. El tracker la transmite por radio con ruta `WIDE1-1` (el digipeater local puede repetirla) y la app añade su propio número de mensaje. La consulta no pasa por `TcpTransport` (que además es solo de recepción) ni por ningún servidor de internet. Si un iGate que oye la consulta decide reenviarla por APRS-IS/TCP-IP, es decisión suya y se permite (no se marca `RFONLY`/`NOGATE`). La app averigua el indicativo propio del tracker con su evento `status`, sus `evt=tx`, su nombre Bluetooth o su GATT (lo guarda **por equipo** en preferencias; una simple deducción no se usa para transmitir); si aún no lo conoce (primer uso), usa el comando `msg` del firmware, que también transmite por RF con ruta `WIDE1-1`. Requiere el tracker conectado por BLE con NUS disponible y transmisión habilitada; en fuentes solo de recepción (SPP/TCP genéricos, demostración) la app muestra «No se pudo enviar ?APRSP» y sigue reintentando cada 5 min.
  - La tarjeta inferior de **Ir a** indica el estado: consulta enviada (con hora) o fallida.
  - **Respuestas en texto «iGate QTH: lat lon»**: algunas estaciones (iGate/digi LoRa) contestan a `?APRSP` con un mensaje de texto con sus coordenadas en vez de una trama de posición (p. ej. `iGate QTH: 38.89 -2.15`). Si ese mensaje llega por RF, la app extrae las coordenadas (`AprsParser.parseQthPosition`) y actualiza la posición del nodo; además suena el tono grave largo por ser respuesta a la consulta pendiente.

### 3.6. Navegador (nuestro nodo)

Se abre con el botón **Navegador** de la pantalla del mapa. Es una pantalla a pantalla completa centrada en **nuestro nodo**, pensada para ver cómo va avanzando nuestro tracker:

- **A quién sigue**: **nuestro nodo** es el tracker conectado, y la app **averigua su indicativo sola**, en este orden de prioridad y **guardándolo por dispositivo** (clave = dirección Bluetooth) para poder alternar entre varios:
  1. **Estado del firmware**: al conectar y cada 10 s se pide `{"cmd":"status"}` por el canal NUS del Chirptenna y se usa su campo `call` (la fuente más fiable); el mismo evento trae el estado GPS que alimenta el indicador **GPS APRS**.
  2. **Sus propias transmisiones**: los `evt=tx` que el tracker anuncia por el canal de eventos, **solo si la trama la origina él** (`ChirptennaEventParser.isOwnTransmission`): las repeticiones de digipeater (`kind=digi` o ruta con `*`) llevan el indicativo de otra estación y **no** se toman como propias.
  3. **El nombre Bluetooth que anuncia**, si tiene forma de indicativo (`OwnCallsign.fromText`: «EA5KGJ-5» o «Tracker EA5KGJ-7 BLE» sí; «LoRaTracker5», «Chirptenna APRS-43E4», «MeshCore-GONCORE1-client» no).
  4. **Las cadenas de identidad del GATT** (perfil Device Information: modelo, número de serie, firmware, hardware, software, fabricante, también dentro de servicios propios del fabricante). El mapa de servicios y características se vuelca al registro de `logcat` (`servicios BLE: …`) para diagnosticar equipos nuevos. El nombre GAP **no** es legible por GATT en Android (se rechaza): para eso está el nombre anunciado del punto 3.
  5. **Deducción** si nada de lo anterior funciona (`OwnStationInference`): la baliza propia llega **directa** (ruta aún sin digipa) y, dentro de 5 minutos, **ese mismo texto de información repetido por un digipeater**; se exigen al menos dos ciclos y la interfaz lo marca como «deducido», porque una estación vecina fuerte puede dar el mismo patrón.
  - Si aún no hay ninguna evidencia, el navegador sigue al tracker con posición más reciente y lo dice expreso («Sin indicativo propio aún: se muestra el tracker con posición más reciente»); la pastilla del mapa muestra «sin nodo propio». La pestaña **Equipo** muestra siempre el resultado con su origen: «Nuestro nodo: EA5KGJ-7 · leído del estado del tracker».
  - Al reconectar con el otro tracker se recupera el indicativo guardado para ese equipo: **no se hereda** del anterior. Las versiones hasta la 1.3.4 guardaban un único valor; la primera vez se asigna al equipo recordado y después ya no se hereda (`own_call_migrated`).
- **Flecha de avance**: el símbolo del tracker es una flecha (azul, con contorno blanco y halo) girada según la **dirección de avance calculada con la última trayectoria**: se busca el punto guardado más reciente que esté al menos 30 m por detrás de la posición actual (como máximo 15 puntos hacia atrás) y se mide su orientación hacia la posición actual. Los desplazamientos menores de 30 m se ignoran, así que el temblor del GPS no hace girar la flecha. Si aún no hay trayectoria, se usa el rumbo del paquete APRS y la pantalla lo aclara («rumbo informado por el APRS (sin trayectoria todavía)»); si tampoco lo hay, la flecha aparece en gris hacia el norte con «Sin rumbo». La misma orientación se repite en el icono de la tarjeta superior.
- **Ruta**: se dibuja el recorrido (línea azul con funda blanca), con un punto verde de inicio, puntos de cada baliza y chevrones cada ~78 dp que indican el sentido de marcha. Se limita a la **última hora** y a un máximo de 250 puntos para que la ficha muestre el recorrido reciente y no todo el historial guardado.
- **Encuadre de 1 km**: al entrar, al pulsar la mira y con cada posición nueva se calcula el zoom que hace falta para que el lado corto del mapa abarque 1 km con la latitud del nodo (`TileMath.zoomForViewWidth`; ≈17,0 en un S21+ en vertical). El máximo del mapa es 17,8 porque osmdroid pide las teselas del zoom entero inferior y las escala. La tarjeta inferior muestra la anchura real de la vista y el zoom. Las demás estaciones se dibujan debajo de la nuestra.
- **Seguimiento en vivo**: cada nueva posición del nodo re-centra el mapa a 1 km. Arrastrar con un dedo libera el seguimiento («Mapa libre · pulsa la mira para volver a seguir», la mira se pone en gris); la mira reactiva el seguimiento y vuelve a la vista de 1 km. Pellizcar para cambiar el zoom no rompe el seguimiento. La pantalla mantiene el brillo activo (`FLAG_KEEP_SCREEN_ON`) mientras está abierta.
- **Cartografía**: como el paquete incluido de Albacete llega hasta zoom 13, a zoom 17 las teselas se reescalan desde su madre (véase 3.4). La tarjeta inferior lo indica en ámbar («Cartografía offline: zoom 13 · la vista se amplía desde ahí») y sugiere descargar más detalle en «Mapas»; si la zona no está descargada en absoluto, avisa «Sin cartografía offline en esta zona». Al descargar la zona visible hasta z17 con **Mapas**, la misma vista deja de estar ampliada y se ve nítida.
- **Solo recepción**: desde esta pantalla no se emite nada (ni `?APRSP` ni mensajes): la posición del nodo llega de sus balizas periódicas. Las emisiones siguen limitadas a «Ir a» (3.5).

---

## 4. Arquitectura

```
APRS-Navigator/
├── app/src/main/
│   ├── AndroidManifest.xml
│   ├── assets/maps/albacete.mbtiles      # Paquete offline incluido (2.720 teselas)
│   ├── java/es/aprsnavigator/app/
│   │   ├── AprsApp.java                  # Application: repositorios y controlador
│   │   ├── aprs/
│   │   │   ├── AprsParser.java           # TNC2, posiciones, terceros, mensajes (ack/?APRSP), NMEA
│   │   │   ├── AprsSoundRules.java       # Qué aviso sonoro corresponde a cada trama
│   │   │   ├── KissDecoder.java          # KISS + AX.25 UI → TNC2
│   │   │   ├── AprsStreamDecoder.java    # Detección texto/KISS + líneas
│   │   │   ├── ChirptennaEventParser.java# Eventos JSON evt=rx / evt=tx y evt=status (GPS) del canal NUS
│   │   │   ├── GeoUtils.java             # Haversine, rumbo, coordenadas
│   │   │   ├── TrackGeometry.java        # Trayectoria: ruta, rumbo de avance, longitud, ventana
│   │   │   ├── OwnCallsign.java          # Indicativo propio leído en nombres/cadenas del equipo
│   │   │   └── OwnStationInference.java  # Deducción «baliza directa + eco de un digi»
│   │   ├── data/
│   │   │   ├── AprsDatabase.java         # SQLiteOpenHelper (nodes/positions/packets)
│   │   │   ├── NodeRepository.java       # Upsert, historial, deduplicación, listeners
│   │   │   ├── NodeClassifier.java       # Rol estimado del nodo
│   │   │   ├── ProvinceCatalog.java      # 52 provincias y bbox
│   │   │   └── AppPrefs.java             # Preferencias de conexión e indicativo propio por equipo
│   │   ├── map/
│   │   │   ├── TileMath.java             # XYZ ↔ TMS, recuento de teselas y zoom ↔ metros
│   │   │   ├── IgnTileSource.java        # URL WMTS IGN Callejero (IGNBaseTodo)
│   │   │   ├── OfflineTileProvider.java  # Proveedor osmdroid 100 % local + ampliación de madre
│   │   │   ├── OfflineTileArray.java
│   │   │   └── OfflineMapManager.java    # MBTiles, regiones, descargas, borrado, cobertura
│   │   ├── model/                        # POJOs (nodo, posición, paquete, región…) + GpsStatusLogic (reglas de los indicadores GPS), GpsIndicatorState y TrackerGpsStatus
│   │   ├── service/
│   │   │   ├── ConnectionController.java # Estado único de conexión y reconexión
│   │   │   ├── AprsService.java          # Servicio en primer plano + notificación
│   │   │   ├── SppTransport.java         # Bluetooth Classic SPP
│   │   │   ├── BleTransport.java         # Bluetooth LE: BLE-KISS + eventos NUS (Chirptenna)
│   │   │   ├── BleScanner.java           # Escaneo BLE (nombre + UUID anunciados)
│   │   │   ├── TrackerSelector.java      # Puntúa y ordena los trackers BLE compatibles de la lista
│   │   │   ├── TcpTransport.java         # Fuente TCP (digipeater/iGate)
│   │   │   ├── DemoTransport.java        # Simulador Albacete
│   │   │   └── BeepPlayer.java           # 4 avisos sonar/radar (SoundPool): tx/rx × corto/largo
│   │   └── ui/
│   │       ├── MainActivity.java         # Navegación inferior, insets y lista manual al abrir sin tracker
│   │       ├── MapFragment.java          # Mapa, búsqueda, ficha, filtro, sonido y seguimiento
│   │       ├── NavigationActivity.java   # Pantalla «Ir a»: GPS + rumbo + distancia offline
│   │       ├── NavigationOverlay.java    # Origen, destino, línea de rumbo y etiquetas
│   │       ├── NavigatorActivity.java    # Pantalla «Navegador»: nuestro nodo, ruta y vista de 1 km
│   │       ├── NavigatorOverlay.java     # Ruta, chevrones de sentido y flecha de avance
│   │       ├── NodeOverlay.java          # Marcadores, etiquetas (indicativo + hora) y ruta
│   │       ├── NodeFilterMenu.java       # Menú de antigüedad de nodos (6 h por defecto)
│   │       ├── NodesFragment.java / NodeAdapter.java
│   │       ├── MapsFragment.java         # Gestor de mapas offline
│   │       ├── ConnectionFragment.java   # Fuente, permisos, BLE, datos
│   │       ├── GpsIndicatorsView.java    # Chips «GPS APRS» y «GPS móvil» (símbolo + satélites, verde/rojo)
│   │       ├── MobileGpsMonitor.java     # GNSS del teléfono: LocationManager + GnssStatus (usados/a la vista)
│   │       └── SearchAdapter.java / UiUtils.java
│   └── res/                              # Layouts Material 3 (incl. activity_navigator.xml, view_gps_indicators.xml), vectores, temas y raw/tx_ping_*.wav + rx_low_*.wav
├── app/src/test/java/…                   # 79 pruebas unitarias JUnit
├── tools/build_albacete_mbtiles.py       # Generador del paquete offline incluido
├── tools/build_sounds.py                 # Generador de los 4 WAV de avisos (ping + ecos)
├── docs/screenshots/                     # Capturas tomadas en emulador Android 15
├── (APK publicado en Releases)
└── README.md
```

### Flujo de datos

```
Tracker APRS ──(SPP / BLE / TCP / Demo)──► Transport
                                              │ bytes
                                              ▼
                                   AprsStreamDecoder
                                   (texto / KISS / NMEA)
                                              │ ParsedPacket
                                              ▼
ConnectionController ──► NodeRepository (SQLite: nodes, positions, packets)
       │                                      │ listener (main thread)
       ▼                                      ▼
  AprsService (FGS)                  MapFragment / NodesFragment / MapsFragment
  notificación                       NodeOverlay (marcadores y ruta)
```

### Base de mapas

`files/maps/offline.mbtiles` es un SQLite con:

- `tiles(zoom_level, tile_column, tile_row, tile_data)`: teselas en esquema TMS (fila = `2^z − 1 − y`), igual que MBTiles. La columna `tile_row` se convierte desde la fila XYZ de osmdroid.
- `regions`: zonas registradas (`name`, bbox, rango de zoom, teselas esperadas, `done`, bytes, `source`). Las regiones `Incluido` son el paquete base; las demás son descargas del usuario.
- `metadata`: metadatos MBTiles.

Al borrar una región de usuario se recorren las teselas y se conservan las que siguen cubiertas por alguna región restante, de modo que el paquete base y las zonas solapadas no se dañan.

---

## 5. Compilación

Requisitos:

- JDK 17
- Android SDK con plataforma **35** y build-tools **35.0.0** (el SDK de Android no se incluye en el repositorio)
- Gradle 8.9 (se usa el wrapper incluido)

`local.properties` (no versionado):

```properties
sdk.dir=C\:\\Users\\migue\\AppData\\Local\\Android\\Sdk
```

Comandos:

```bash
export JAVA_HOME=/ruta/al/jdk-17
export ANDROID_HOME=/ruta/al/android-sdk

./gradlew assembleDebug          # genera app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest      # 79 pruebas unitarias
./gradlew lintDebug              # análisis estático (0 errores)
```

En Windows: `gradlew.bat assembleDebug`, etc.

Dependencias principales: AndroidX AppCompat/Core/Fragment/ConstraintLayout/RecyclerView, Material Components 1.12 (Material 3), osmdroid 6.1.18 y JUnit 4. Todo lo demás (SQLite, Bluetooth, HTTP, notificaciones) usa las API de Android.

### Regenerar el paquete de Albacete

```bash
python tools/build_albacete_mbtiles.py
```

Descarga las 2.615 teselas de la provincia (zoom 7-13) y las 105 teselas adicionales del entorno a zoom 7-10 desde el WMTS del IGN (capa Callejero `IGNBaseTodo`), y genera `app/src/main/assets/maps/albacete.mbtiles` (26.308.608 bytes, 25,1 MiB). El archivo incluye en `metadata` el estilo (`map_style=callejero`) y la versión del paquete (`bundle_version=2`) y se empaqueta sin compresión adicional en el APK.

### Regenerar los sonidos

```bash
python tools/build_sounds.py
```

Genera los cuatro WAV de `app/src/main/res/raw/` (22.050 Hz, mono, 16 bits) con timbre de sonar/radar: un ping con ataque rápido y caída exponencial seguido de ecos atenuados y ligeramente desafinados hacia abajo. `tx_ping_short.wav` y `rx_low_short.wav` duran 0,28 s (ping de 70 ms + 2 ecos); `tx_ping_long.wav` y `rx_low_long.wav` duran 1,08 s (ping de 180 ms + 4 ecos cada 220 ms). Las transmisiones usan 1568 Hz (agudo) y las recepciones 659,25 Hz (grave).

---

## 6. Pruebas y verificación

- **79 pruebas unitarias JUnit** (todas en verde):
  - `AprsParserTest` (11): coordenadas QTH en mensajes de respuesta (`iGate QTH: 38.89 -2.15`), posición sin comprimir con rumbo/velocidad/altitud, posición con marca de tiempo, posición comprimida base-91, curso/velocidad comprimidos, terceros, **trama real de Chirptenna con SSID 17**, estado/mensaje, **mensajes con `{id}`, `?APRSP` y `ack`**, rechazo de paquetes inválidos, NMEA RMC/GGA con checksum.
  - `ChirptennaEventParserTest` (8): evento real `evt=rx` del tracker, baliza propia `evt=tx` (`kind=beacon`), **consulta transmitida `evt=tx` `kind=msg` `?APRSP`**, **indicativo propio solo de las tramas que origina el tracker** (un `evt=tx` `kind=digi` o con la ruta ya usada `…*,` no lo impone; una trama `rx` tampoco), **estado GPS del evento `evt=status`** (`gps.present`, `gps.fix`, `gps.sats`; con fijación, buscando satélites, sin módulo GPS o sin el campo `sats`), rechazo de `status` sin bloque `gps` u otros eventos, escapes JSON, eventos no válidos/JSON inválido.
  - `GpsStatusLogicTest` (10): **«GPS APRS»**: desconectado siempre rojo y «–»; con `status` del tracker, verde solo con fijación fresca y satélites del firmware, rojo con satélites si no hay fijación, y rojo si el estado caduca (sin caer a las balizas); en BLE-KISS sin `status`, verde por baliza propia reciente y «–», rojo al pasar la ventana de 20 min; **«GPS móvil»**: rojo con 0 sin permiso o proveedor desactivado, verde con satélites usados si la fijación es reciente (≤ 15 s), rojo con satélites a la vista si caduca o no hay fijación.
  - `AprsSoundRulesTest` (5): baliza transmitida → ping corto; consulta `?APRSP` transmitida → ping largo; otras transmisiones (ack, digi, telem, msg normal) → silencio; recepción normal (otras estaciones/digis) → tono grave corto y respuesta del destino a la consulta (ACK/REJ, posición o mensaje) → tono grave largo; lectura de los avisos de firmware «Acuse (ack) de …» / «Rechazo (rej) de …» (español e inglés).
  - `AprsStreamDecoderTest` (3): líneas de texto + NMEA, trama KISS/AX.25 con digipeater y escapes, tramas de comando no dato.
  - `NodeClassifierTest` (3), `GeoUtilsTest` (3), `ProvinceCatalogTest` (3), `DemoTransportTest` (2).
  - `TileMathTest` (8): tesela de Albacete y rango de teselas, **zoom necesario para ver 800 m y su conversión inversa (anchura real de la vista)**, resolución que se duplica por nivel de zoom, y **recorte de la tesela madre al ampliar** (hijos de 16 px en una madre de 256, sin solapes ni desbordes).
  - `TrackGeometryTest` (7): **rumbo de avance calculado con la última trayectoria** (manda el último tramo, no la dirección general del recorrido), desplazamientos menores de 30 m no definen rumbo y caen al rumbo APRS, trayectoria de un solo punto, **la última posición del nodo se añade a la ruta solo si aporta un punto nuevo**, longitud y duración del recorrido, ventana de la última hora con tope de puntos y normalización de rumbos (360° → 0, −90° → 270, NaN/∞ descartados).
  - `TrackerSelectorTest` (7): detección de Chirptenna por nombre sin UUID, descarte de dispositivos ajenos (bandas, auriculares, sin nombre), prioridad BLE-KISS > NUS > HM-10 > nombre, prioridad absoluta del tracker recordado aunque no anuncie nombre/UUID o tenga menos señal, desempate por RSSI, UUID en mayúsculas/forma corta y entradas nulas.
  - `OwnCallsignTest` (5): lectura del indicativo en textos del equipo («EA5KGJ-5», «Tracker EA5KGJ-7 BLE», «TNC W1AW KISS», «APRS - EA5KGJ») y rechazo de nombres de producto que no lo son (**«LoRaTracker5»**, **«Chirptenna APRS-43E4»**, «MeshCore-GONCORE1-client», «MIK3_b320», «JR-CB3», «v1.2.3», «HM-10»), SSID imposibles (`EA5KGJ-123`) e indicativos demasiado largos, y primera coincidencia cuando hay varias.
  - `OwnStationInferenceTest` (5): deducción por **baliza directa + eco repetido por un digi** (hace falta más de un ciclo), estaciones vistas solo directas o solo repetidas no son candidatas, el eco debe coincidir en el texto de información y caer dentro de la ventana de 5 min, gana la estación con más evidencia, y se ignoran tramas que no son de posición (con `reset()`).
- **Lint**: `lintDebug` termina sin errores.
- **Verificación en emulador Android 15 (API 35)**:
  - Arranque limpio, copia del paquete offline de Albacete y renderizado del mapa sin red.
  - Fuente de demostración: 12 nodos, seguimiento de tracker, ruta, selección por marcador y por etiqueta, búsqueda por indicativo y por coordenadas.
  - Descarga real de una zona visible (3.021 teselas, zoom 11–16) desde el WMTS del IGN, visualización de las teselas z15 descargadas y borrado posterior comprobando que la base vuelve exactamente a las 2.720 teselas incluidas.
  - Fuente TCP contra un servidor local que emite líneas APRS TNC2 (paquetes recibidos, nodos creados y registro de actividad).
  - Servicio en primer plano y notificación activos (`isForeground=true`, tipo `connectedDevice`).
  - Diálogo de provincia, estimaciones, límite de tamaño y estados de error.
  - **Versiones 1.1.x**: etiquetas de nodo con indicativo y hora de última trama; menú de antigüedad con 6 h seleccionadas por defecto; interruptor de sonido en el mapa (icono de altavoz con y sin sonido, preferencia persistida; carga y reproducción de `beep.wav` con SoundPool comprobadas en logcat); pantalla **Ir a** con ubicación simulada por GPS (`geo fix`): distancia y rumbo calculados (60 km / 314° NO y actualización a 63 km / 304° NO al mover la posición), flecha girada, línea de rumbo, marcador «Tú», destino con su última hora y tarjeta de destino.
- **Prueba en teléfono real (Samsung Galaxy S21+, SM-G996B, Android 15)**:
  - Instalación del APK, arranque, mapa offline de Albacete y modo demostración (12 nodos, servicio en primer plano y notificación).
  - Escaneo BLE desde la app y detección de un tracker real **Chirptenna APRS-43E4** (`02:00:00:00:00:01`, firmware `0.1.1b4`, placa `nrf52_promicro_diy_tcxo`, indicativo `EA5KGJ-7`).
  - Conexión BLE y suscripción a **BLE-KISS** (`00000003-ba2a-46c9-ae49-01b0961f68bb`) y al canal NUS de eventos (`6e400003-…`, solo lectura); ambos CCCD confirmados con estado 0.
  - **Recepción de tramas reales confirmada en el teléfono**: `EA5WA-7`, `EA5KGJ-17` (digipeater, «Parque Abelardo») y `EB5RCA-15`, mostradas en el mapa y en la lista de nodos (3 paquetes, 3 nodos reales tras borrar los nodos de demostración).
  - La app interpreta también los eventos `evt=tx` del mismo canal: así aparecen las balizas propias del tracker (`EA5KGJ-7`, cada 15 minutos) aunque no las repita un digipeater.
  - Durante las pruebas se comprobó que el firmware 0.1.1b4 no entrega por BLE-KISS las tramas cuya ruta incluye SSID mayor que 15 (su conversor AX.25 las descarta); la app las recibe por el canal NUS de eventos `evt=rx` y las decodifica igualmente. Sin ese canal, solo llegarían las tramas AX.25 compatibles.
  - **Versión 1.1.1 instalada y probada en el S21+**: conexión BLE-KISS + eventos con Chirptenna; 9 nodos (8 con posición) dentro de la ventana de 6 h; etiquetas del mapa y lista de nodos con la hora de última trama; «Ir a» con el GPS real del teléfono hacia estaciones recibidas por radio; el encuadre se limita al mayor detalle offline disponible (z13 con el paquete base) y muestra el mapa de Albacete en lugar de teselas vacías.
  - **Versión 1.1.2** (pitido normal de 55 ms para tramas recibidas y el mismo tono de 110 ms para tramas transmitidas por el tracker): 31 pruebas en verde, lint sin errores, instalada en el S21+, conectada al Chirptenna por BLE-KISS + eventos, con sonido activado y servicio en primer plano. Incluye `beep.wav` (55 ms) y `beep_long.wav` (110 ms). El pitido largo se dispara con los eventos `evt=tx` del tracker (baliza propia cada 15 min), cubierto por `ChirptennaEventParserTest`.
  - **Versión 1.2.0 (mapa Callejero)**: paquete de Albacete regenerado con la capa `IGNBaseTodo` del IGN (2.720 teselas, 25,1 MiB; APK de 31,8 MiB), URLs de descarga y atribuciones cambiadas a Callejero, migración automática de la base de mapas antigua (si `map_style`/`bundle_version` no coinciden, se sustituye por el paquete Callejero), 31 pruebas en verde y lint sin errores. Verificado en el S21+ e instalado, con «Ir a» mostrando el mapa Callejero a 28 km / 247° SO de `EA5GXB-10`.
  - **Versión 1.2.1 (consulta de posición `?APRSP` en «Ir a»)**: 31 pruebas en verde, lint sin errores, instalada y probada en el S21+ con el Chirptenna. Al abrir «Ir a» hacia `EA5HIR-10`, los registros muestran `consulta APRS -> EA5HIR-10 [?APRSP]: escrita en NUS`, el firmware responde `evt=ok` y transmite el mensaje con el indicativo propio `EA5KGJ-7` (`evt=tx` sin posición); la tarjeta inferior muestra «Consulta de posición ?APRSP a EA5HIR-10 enviada al tracker (18:35) · se repite cada 5 min.». El ciclo se cancela en `onPause` al salir de la pantalla.
  - **Versión 1.3.1 (avisos sonoros tipo sonar/radar y consultas `?APRSP` solo por RF)**: 38 pruebas en verde, lint sin errores. Cuatro WAV con eco (cortos 0,28 s; largos 1,08 s): `tx_ping_short/long` y `rx_low_short/long`. En el S21+ con el Chirptenna se comprobaron en logcat `suena tx_ping_largo` en cada consulta transmitida, `suena rx_grave_corto` en tramas recibidas (mensaje propio repetido por el digi y ACK de `EA5HIR-10`, p. ej. `ack15`, con el aviso de firmware `Acuse (ack) de EA5HIR-10 {15}` como respaldo cuando el `evt=rx` se pierde), y que las consultas salen como `consulta APRS RF -> EA5KGJ-7>APZCHT,WIDE1-1::<destino>:?APRSP{id}` (siempre por RF desde la app/tracker; si un iGate las reenvía por APRS-IS/TCP-IP, la ruta `TCPIP` la añade esa estación, no la app).
  - **Versión 1.3.2**: interpreta como posición los mensajes de respuesta «iGate QTH: lat lon» (p. ej. los de `EA5HIR-10`, `EA5GXB-10` o `EA5GTE-12`), con 39 pruebas en verde y lint sin errores. Verificado en el S21+ con el Chirptenna: a las 20:03:09 llegó `EA5HIR-10>APLRG1,WIDE1-1::EA5KGJ-7 :iGate QTH: 38.997 -1.870` y el nodo `EA5HIR-10` quedó actualizado a 38.997, -1.870. En una prueba suave de 5 min (20:05:36–20:10:36, build temporal con intervalo de 1 min) se enviaron 5 consultas `?APRSP` a `EA5HIR-10` (una por minuto) y la app recibió 11 tramas de otras estaciones: 9 de `EA5HIR-10` (4 QTH y 5 ACK), 1 QTH de `EB5RCA-15` y 1 QTH de `EA5KGJ-17`, además de 2 ecos de nuestras propias consultas; sonaron 9 tonos graves largos y 4 cortos, y los nodos `EA5HIR-10`, `EB5RCA-15` y `EA5KGJ-17` actualizaron posición. El test de estrés de 19:49:41–19:54:41 no recibió nada porque el tracker dejó de entregar tramas entrantes durante ese periodo; la recepción se recuperó a partir de las 20:01.
  - **Versión 1.3.3 (conexión automática al abrir la app)**: 46 pruebas en verde, lint sin errores. Al abrir la app desde el teléfono (icono o acceso directo), sin conexión activa, se pide el permiso de Bluetooth si falta, se ofrece activar el Bluetooth si está apagado y se escanea hasta 9 s para conectar automáticamente al mejor tracker BLE disponible (primero el recordado; si no, BLE-KISS > NUS > HM-10 > nombre reconocible, con desempate por RSSI) y guardarlo. Verificado en el S21+ con el Chirptenna:
    - App forzada a cerrar y abierta desde el acceso directo de inicio: escaneo iniciado a las 20:32:31, `Chirptenna APRS-43E4` (`02:00:00:00:00:01`, servicio BLE-KISS `00000001-…`) detectado en ~0,5 s, conexión GATT y notificaciones BLE-KISS + NUS activadas a las 20:32:33, servicio en primer plano y mapa mostrando «Bluetooth LE · conectado» sin tocar **Equipo**.
    - Estando conectada, con la app en segundo plano (inicio) durante 15 s el servicio siguió en primer plano y la conexión activa; al reabrir la app no se relanzó ningún escaneo ni se cortó la conexión.
    - Con un MAC guardado inexistente a propósito, el escaneo de 9 s (20:28:56–20:29:05) vio 19 dispositivos BLE (TV, Fire TV, lámpara, etc.), descartó los no compatibles, eligió `Chirptenna APRS-43E4` por UUID BLE-KISS/nombre y reescribió las preferencias con su MAC y nombre correctos.
    - Desconexión manual desde **Equipo** (servicio detenido, sigue desconectada mientras no se salga): al volver a abrir la app se lanzó de nuevo el escaneo y reconectó sola en ~1,4 s.
    - Con el Bluetooth del teléfono apagado, al abrir la app aparece el diálogo «Activar Bluetooth»; al pulsar **Cancelar** no se insiste ni se escanea; tras salir y reabrir, **Activar** → diálogo del sistema **Permitir** → Bluetooth encendido → búsqueda automática y conexión al Chirptenna.
    - Permiso `BLUETOOTH_SCAN` revocado antes de abrir: la app lo volvió a solicitar, lo obtuvo y se conectó automáticamente.
  - **Versión 1.3.4 (navegador de nuestro nodo y ampliación de teselas offline)**: 67 pruebas en verde y lint sin errores. Verificado en el emulador Android 15 (1080 × 2400, 420 dpi) con datos limpios y la fuente de demostración:
    - La tarjeta **Navegador** aparece bajo el buscador y, como aún no hay indicativo propio aprendido, muestra «sin nodo propio»; la pantalla arranca con el estado vacío («Todavía no hay ningún tracker con posición en este teléfono», «Sin rumbo», «Ruta: sin trazado») sin cortar el mapa ni cerrar la actividad.
    - Con `EA5DEMO-8` en movimiento (baliza cada 1,6 s), la flecha del nodo apunta NE y su rumbo cambia con la trayectoria: `Rumbo 57° NE` → `Rumbo 63° NE` → `Rumbo 105° E` según gira el simulador, siempre con «dirección según la última trayectoria». La etiqueta del marcador repite indicativo, hora, rumbo y velocidad, y la ruta se dibuja con chevrones de sentido y punto de inicio.
    - **Vista de 800 m**: `Vista: ≈ 800 m de anchura · zoom 17.3` al entrar y tras pulsar la mira; con el botón `−` pasa a `≈ 1.6 km · zoom 16.3` y con `+` se queda en `≈ 573 m · zoom 17.8` (tope del navegador), con la tarjeta siguiendo el zoom en vivo.
    - **Ampliación de la tesela madre**: con el paquete base (zoom 7-13) la vista a 800 m muestra el callejero ampliado y continuo —no un mosaico de avisos— y la tarjeta lo avisa en ámbar: «Cartografía offline: zoom 13 · la vista se amplía desde ahí (descarga más detalle en «Mapas»)».
    - **Seguimiento**: al llegar posiciones nuevas el mapa se re-centra solo («Siguiendo a EA5DEMO-8» con punto verde); al arrastrar con un dedo pasa a «Mapa libre · pulsa la mira para volver a seguir» y la mira se grisifica; al pulsarla vuelve a centrar y recupera la vista de 800 m.
    - Con `tracker_callsign` definido en preferencias, tanto el botón del mapa como la pantalla cambian al nodo propio: pastilla «Navegador / EA5DEMO-8» y nota «Indicativo propio aprendido de tu tracker», sin saltar a otros trackers entre balizas.
  - **Versión 1.3.4 instalada y probada en el S21+ (SM-G996B, Android 15) con el Chirptenna `02:00:00:00:00:01`**:
    - Actualización por encima de la 1.3.3 (`versionName=1.3.4`, `versionCode 15`), arranque con conexión automática (BLE-KISS + canal NUS) y la pastilla del mapa mostrando «Navegador / EA5KGJ-7».
    - Abierta la pantalla, sigue a nuestro nodo con `Vista: ≈ 800 m de anchura · zoom 17,0`: el tracker solo tiene una posición guardada —la baliza defectuosa de las 13:43, `50,68719° N · 177,51345° O`—, así que la flecha sale con el rumbo del paquete (`Rumbo 352° N · rumbo informado por el APRS (sin trayectoria todavía)`), la ruta como «Ruta: sin trazado (solo hay una posición)» y el aviso rojo «Sin cartografía offline en esta zona · descárgala en «Mapas»». El zoom calculado a 50,7° de latitud es 17,0 para los mismos 800 m, frente a 17,3 en Albacete: la escala se ajusta a la latitud y al ancho de pantalla.
    - Para ver el caso con cobertura se cambió temporalmente `tracker_callsign` a una estación real de Albacete (`EA5KGJ-17`): la pantalla se centró en `(posición omitida)` con `Vista: ≈ 800 m de anchura · zoom 17,3` y el **Callejero de Albacete ampliado desde el zoom 13** (mapa continuo, sin mosaico de teselas vacías), con la nota en ámbar «Cartografía offline: zoom 13 · la vista se amplía desde ahí (descarga más detalle en «Mapas»)». Como esa estación no se mueve ni informa rumbo, la flecha quedó gris hacia el norte con «Sin rumbo · Falta movimiento (o un rumbo APRS) para orientar la flecha». Después se restauró el indicativo propio a `EA5KGJ-7`.
    - **Sin emisiones desde el navegador**: el búfer de `logcat` del teléfono abarca 22:10–22:23 (incluida la sesión del navegador entre las 22:11 y las 22:16) y solo contiene dos líneas de emisión, ambas de las 22:20 con la pantalla «Ir a» abierta: `consulta APRS RF -> EA5KGJ-17 [?APRSP]: EA5KGJ-7>APZCHT,WIDE1-1::EA5KGJ-17:?APRSP{1 (escrita en NUS)` y su eco `evento NUS tx: … kind=raw msg=?APRSP`.
    - **Regresión de «Ir a»** tras refactorizar el mapa (`UiUtils.createOfflineMap`) y el tope de zoom (`maxFullCoverageZoom`): 252 m, «Rumbo 58° NE · en línea recta», marcador «Tú» + destino con su hora, tarjeta de destino y consulta enviada a las 22:20 (`evento NUS tx: EA5KGJ-7 tipo=MESSAGE kind=raw msg=?APRSP`). El `ack1` de `EA5KGJ-17` recibido a las 22:21, ya fuera de la pantalla, sonó como recepción normal (`suena rx_grave_corto`) porque al salir se cancela la consulta pendiente.
    - **Corregido: el indicativo propio lo corruptía el tráfico repetido por digipeater.** Durante la prueba con el Chirptenna se vio que la pastilla del mapa cambió sola de `EA5KGJ-7` a `EA5KGJ-17`: el canal NUS del firmware anuncia también las tramas que el tracker **repite** como digipeater (`evt=tx`, `kind=digi` o ruta con `*`) y la app tomaba el origen de esas tramas ajenas como «indicativo propio», lo que además habría enviado las consultas `?APRSP` con un indicativo equivocado. Desde la 1.3.4 solo las tramas originadas por el tracker (`ChirptennaEventParser.isOwnTransmission`) definen el indicativo y el estado del firmware manda: al conectar se pide siempre (`estado del tracker solicitado por NUS: ok`, 22:41:55). Comprobado con la versión final: tras abrir la app (conexión automática a las 22:41:53), con el navegador en primer plano y tráfico real entrando, `tracker_callsign` se mantiene en `EA5KGJ-7` durante más de 2,5 min de muestreo y la pastilla muestra «Navegador / EA5KGJ-7».
  - **Versión 1.3.6 (conexión manual: elegir tracker de la lista e introducir indicativo y SSID)**: 67 pruebas en verde y lint sin errores. Instalada y probada en el S21+ (SM-G996B, Android 15) partiendo de datos borrados (`pm clear`):
    - Arranque sin tracker guardado: no se conecta a nada; abre **Equipo** (estado «Desconectado», 0 nodos), pide los permisos de Bluetooth y muestra la lista de dispositivos BLE. Ya no se busca ni conecta Chirptenna automáticamente.
    - En la lista aparecen `LoRaTracker5` (`02:00:00:00:00:02`) y `Chirptenna APRS-43E4` (`02:00:00:00:00:01`). Al elegir `LoRaTracker5` se abre **Configurar tracker** pidiendo indicativo y SSID: con `EA5KGJ` y `5`, al pulsar **Aceptar** se guardan `own_call_D1:DB:49:7D:AC:D4=EA5KGJ-5` (origen `manual`), `tracker_ssid_D1:DB:49:7D:AC:D4=5`, `ble_mac`, `ble_name` y `source_type=ble`, y conecta al momento: «Conectado · Bluetooth LE · LoRaTracker5 · 02:00:00:00:00:02 · BLE-KISS» y «Nuestro nodo: EA5KGJ-5 · introducido manualmente».
    - Al forzar cierre y reabrir con el tracker guardado, la app se reconecta sola a `LoRaTracker5` sin escanear ni tocar Chirptenna; el indicativo manual se mantiene (en una prueba previa con `EA5KGJ-7`, la pastilla del **Navegador** lo mostró tras reiniciar y la conexión siguió a `LoRaTracker5`).
    - Nota: `LoRaTracker5` es en realidad `EA5KGJ-5`; el `EA5KGJ-7` de la primera prueba fue solo un valor de prueba. Base de datos y preferencias se borraron con `pm clear` antes de la prueba y de nuevo al terminar, para que los trackers se vayan añadiendo manualmente.
  - **Versión 1.3.7 (indicadores GPS «GPS APRS» y «GPS móvil»)**: 79 pruebas en verde y lint sin errores. Instalada y probada en el S21+ (SM-G996B, Android 15) con `LoRaTracker5` conectado por BLE-KISS (`EA5KGJ-5`):
    - Con permiso de ubicación precisa concedido y el mapa visible, los chips aparecen bajo la tarjeta **Navegador** (`gps_indicators` en 34–596 px, sin tapar los controles de zoom): **GPS APRS** en **verde** con «–» y descripción «GPS APRS: funcionando; el tracker no informa del número de satélites» (el firmware LoRa_APRS_Tracker no envía satélites por BLE-KISS; la señal de vida fue la baliza propia `EA5KGJ-5` recibida a las 11:16 y guardada en la base, dentro de la ventana de 20 min). **GPS móvil** en **rojo** con los satélites a la vista (1 → 3 en interior, `GnssStatus.Callback` activo), descripción «GPS móvil: sin posición, 3 satélites a la vista»; sin fijación GPS en interior no llega a verde (la lógica de fijación reciente está cubierta por `GpsStatusLogicTest`).
    - Sin permiso de ubicación, **GPS móvil** muestra «0» en rojo y «GPS móvil: sin permiso de ubicación. Toca para concederlo.». Al tocar **GPS móvil** se muestra el estado; al tocar **GPS APRS** se abre la pestaña **Equipo**. Al cambiar a **Equipo** y volver a **Mapa**, los indicadores se actualizan de nuevo (el monitor GNSS solo está registrado con el mapa visible).
    - `ChirptennaEventParser.parseStatusGps` añade el estado GPS al evento `status` ya usado para el indicativo; `BleTransport` pide `{"cmd":"status"}` al conectar y cada 10 s cuando hay canal NUS (sin cambios para BLE-KISS puro, que no tiene ese canal). No se pudo probar en directo el indicador verde de **GPS APRS** con un Chirptenna (no conectado en esta sesión): la ruta `status` → `onTrackerGps` → `ConnectionSnapshot` → `GpsStatusLogic.tracker` está cubierta por las pruebas unitarias y el formato de `statusJson` se verificó en las fuentes del firmware.
- **No probado con hardware físico**: la ruta Bluetooth SPP (trackers clásicos) está implementada y compilada, pero no se ha enlazado con un tracker SPP real. La lista manual de dispositivos BLE y la conexión al tracker elegido sí se han probado; SPP, TCP y demostración se siguen eligiendo y conectando manualmente desde **Equipo**.

---

## 7. Limitaciones y notas

- **APRS**: se decodifican posiciones APRS sin comprimir y comprimidas, terceros, mensajes, estados, KISS/AX.25 y NMEA. No se decodifican Mic-E, objetos/items, boletines ni datos meteorológicos completos; los paquetes no reconocidos se registran como `OTHER` y mantienen vivo el nodo.
- **Indicativos**: en texto se admiten indicativos de hasta 9 caracteres alfanuméricos más SSID; AX.25 mantiene el límite de 6+SSID.
- **Bluetooth**: el tracker debe estar previamente emparejado por el usuario (SPP) o anunciar una característica notificable (BLE). La app no empareja; en BLE activa notificaciones (CCCD), escucha y, si hay canal NUS de control (Chirptenna), escribe en él el estado `{"cmd":"status"}` al conectar y cada 10 s, y la consulta `?APRSP` solo durante «Ir a». En Chirptenna 0.1.1b4 algunas tramas no pasan por BLE-KISS por el límite de SSID de AX.25; se capturan por el canal de eventos NUS en modo lectura.
- **TCP**: no implementa el protocolo de login de APRS-IS; está pensado para digipeaters/iGates locales que emiten el flujo directamente.
- **Mapas**: la disponibilidad y los términos del WMTS del IGN son responsabilidad del proveedor; las descargas están limitadas a 60.000 teselas por operación. El detalle guardado llega como máximo hasta el zoom 17 (mínimo 7). Por encima de lo descargado el mapa **se reescala desde la tesela madre** (hasta 32× lineal): se ve borroso pero continuo, y solo aparece el aviso «Sin mapa offline» cuando en la zona no hay nada guardado ni por encima.
- **Ir a**: la navegación es en línea recta (rumbo + distancia), sin cálculo de ruta por carreteras ni geocodificación postal offline. Usa el GPS del teléfono; sin fijación GPS no hay distancia ni rumbo, solo el destino en el mapa. Si el nodo está fuera de las teselas descargadas se muestra el aviso «Sin mapa offline».
- **Navegador**: sigue a nuestro nodo, no calcula rutas por calles ni da indicaciones de giro. La flecha necesita recorrido: con una sola posición, o con desplazamientos menores de 30 m, no hay rumbo de avance (se usa el rumbo del paquete APRS si lo informa). La vista de 1 km depende del detalle guardado: con el paquete base de Albacete (z13) se muestra ampliado desde z13; para verlo nítido hay que descargar la zona hasta z16-z17 en **Mapas**. Si el nodo está fuera de cualquier zona descargada no hay mapa que ampliar.
- **Filtro de 6 horas**: los nodos fuera de la ventana no se muestran ni cuentan, pero no se borran de la base; al ampliar el intervalo vuelven a aparecer. El valor elegido se guarda en preferencias.
- **Sonido**: cuatro avisos tipo sonar/radar (ping agudo para transmisiones del tracker, tono grave para recepciones; cortos de 0,28 s con un eco y largos de 1,08 s con cola de ecos). Los paquetes recibidos duplicados dentro de la ventana de deduplicación no suenan. La respuesta a la consulta `?APRSP` se reconoce por proceder del destino mientras la consulta sigue pendiente: sirve su ACK/REJ, una posición suya o un mensaje de respuesta (como el «iGate QTH…» de algunas estaciones). El resto de recepciones (incluido un ACK de una estación a la que no estamos consultando) suenan con el tono corto. En modo demostración suena con cada posición simulada; se puede silenciar con el altavoz del mapa.
- **Cambio de estilo de mapa (1.2.0)**: al actualizar desde una versión con el mapa MTN, la app detecta que la base de mapas no es del estilo Callejero y sustituye el paquete incluido por el nuevo. Las zonas de usuario descargadas con el estilo antiguo se eliminan y deben volver a descargarse (el paquete de Albacete incluido se restaura automáticamente).
- **Consulta `?APRSP`**: solo se envía mientras la pantalla «Ir a» está en primer plano (al entrar y cada 5 minutos). Ni el mapa, ni la lista de nodos, ni el **Navegador** emiten nada: el navegador se alimenta solo de las balizas que el tracker manda por radio. Se transmite siempre por RF a través del tracker con ruta `WIDE1-1` mediante el comando `raw` del NUS (Chirptenna); la app y el tracker nunca envían consultas por TCP-IP ni usan internet para esto. Otras estaciones (iGate) sí pueden reenviar por TCP-IP/APRS-IS lo que reciban por RF si así lo deciden. Requiere el tracker conectado, con transmisión habilitada, y que la estación destino soporte consultas APRS dirigidas. No se envían mensajes en ninguna otra pantalla.
- **Indicativo propio**: si se introduce al configurar el tracker (indicativo + SSID en **Configurar tracker**), se guarda por dirección Bluetooth y tiene prioridad sobre todo lo demás; en **Equipo** aparece como «introducido manualmente». Si no se indica, la app lo averigua, por este orden, en el estado del firmware (`status`), en sus tramas transmitidas (`evt=tx` originadas por él), en el nombre Bluetooth que anuncia y en las cadenas GATT del perfil Device Information. Si nada de eso hay, lo **deduce** (baliza directa + eco de un digi, tras 5 min de margen) y lo dice en **Equipo** y en el **Navegador**. La deducción **nunca se usa para transmitir**: las consultas `?APRSP` salen con el indicativo confirmado por el equipo o, si no se conoce, con el comando `msg` del firmware (que usa el que el tracker tiene configurado). Una estación vecina fuerte puede confundir la deducción; al llegar la respuesta formal del tracker se corrige sola. Con **Bluetooth SPP** y **TCP** no hay canal de estado: se usa el nombre del dispositivo y, en su defecto, la deducción.
- **Indicadores GPS**: el número de satélites de **GPS APRS** solo está disponible en trackers que publiquen su estado por NUS (Chirptenna, evento `status`, que la app pide al conectar y cada 10 s); en BLE-KISS puro (como `LoRaTracker5`), SPP y TCP el chip muestra «–» y solo distingue si hay posición propia reciente. La ventana de 20 min para BLE-KISS presupone balizas periódicas del tracker (en LoRa_APRS_Tracker con SmartBeacon, cada ~2 min parado); si el tracker tarda más entre balizas o está desconectado, el chip se pone rojo aunque el GPS funcione. **GPS móvil** requiere permiso de ubicación precisa (para `GnssStatus` y el proveedor GPS); con solo ubicación aproximada, sin permiso o con la ubicación desactivada muestra 0 en rojo. Los indicadores están en la pantalla del mapa (no en «Ir a» ni en «Navegador») y el monitor GNSS solo se registra con el mapa visible.
- **APK**: El APK `APRS-Navigator-1.3.9.apk` de [Releases](https://github.com/miguelleonmanzano/APRS/releases) es una compilación *debug* firmada con la clave de depuración de Android; para publicar en Google Play u otra tienda hay que generar y firmar una *release* con clave propia.
- **Datos**: todo el historial se guarda en el almacenamiento privado de la app. Desinstalar la aplicación borra nodos, historial y mapas descargados (el paquete de Albacete se vuelve a copiar al reinstalar).

---

## Licencia

Código bajo licencia [MIT](../LICENSE). La cartografía incluida (`albacete.mbtiles`) y las capturas de mapa son © Instituto Geográfico Nacional de España (CC BY 4.0) y no quedan cubiertas por la licencia MIT. osmdroid se distribuye bajo Apache 2.0.
