# Protocolo BLE del tablero Hunk 250R (según la app Hero Global `com.hero.gbcustomer`)

Obtenido leyendo la app oficial (interoperabilidad, uso personal).
**Verificado en la moto:** handshake, llamada entrante (`\n2…`), perdidas (`\n5NN`) y SMS (`\n60N`).
El resto viene del código de la app y está implementado en [Cluster.kt](../app/src/main/java/com/hunk/app/Cluster.kt)
pero sin probar en la moto (marcado abajo).

## 1. Servicio y características
Servicio `E837D9A2-9C49-4493-9547-8E6918A59CA8`

| Nombre en la app | UUID | Propiedad | Uso |
|---|---|---|---|
| TX | `B792A4BB-DB87-436A-9066-DB63C5FB3F00` | NOTIFY | Moto -> teléfono |
| RX | `64AECB40-849A-44F1-934F-ADDC4B316423` | WRITE_NR | Teléfono -> moto (mensajes) |
| TX_CREDITS | `36E8614B-2DED-45C1-9AD3-C9F59A01F21E` | INDICATE | Créditos que anuncia la moto |
| RX_CREDITS | `F535DD6E-7975-4ABD-9719-491E38A81179` | WRITE | Créditos que da el teléfono |

## 2. Handshake (VERIFICADO)
1. Conectar GATT y descubrir servicios (la moto debe estar vinculada/bond en Android).
2. `requestMtu(65)`.
3. Al cambiar MTU: activar **INDICATE** (CCCD) en TX_CREDITS.
4. Al confirmarse: activar **NOTIFY** en TX.
5. Al confirmarse: escribir **1 byte `0x0A`** en RX_CREDITS (con respuesta). Conexión establecida.
   La moto responde por TX_CREDITS con `0A`; después de cada mensaje que recibe devuelve `01`.

## 3. Envío de mensajes (teléfono -> moto)
- Se escribe en RX con **WRITE_NR (sin respuesta)**, **un mensaje a la vez**: el siguiente se envía al
  recibir el callback `onCharacteristicWrite` del anterior.
- Sin fragmentar y sin checksum. Es **texto**: `"\n" + <tipo><campos> + "\n"`. UTF-8 (la navegación usa CP-1252; idéntico en ASCII).
- Relleno de campos de nombre/número: se agrega `~` hasta **18** caracteres (el original agrega `17-len+1`).

| Tipo | Significado | Formato | Estado |
|---|---|---|---|
| `2` | Llamada entrante | `\n2` + nombre/número (ASCII, máx 17) + `\n`. La app lo reenvía **cada 1 s** mientras suena | verificado |
| `5` | Llamadas perdidas | `\n5` + conteo 2 dígitos + `\n` | verificado |
| `60` | Mensajes sin leer | `\n60` + conteo + `\n` | verificado |
| `7` | Llamada activa | `\n7` + quien(18) + `2` + quien(18) + `0` + hora(6) + volumen(1) + `\n` | sin probar |
| `7` | Llamada saliente | igual pero estado `4` y el último carácter es `d` en vez del volumen | sin probar |
| `7` | Sin llamada | `\n7` + 18`~` + `0` + 18`~` + `0` + 6`~` + `d\n` | sin probar |
| `1` | Navegación | ver abajo | sin probar |
| `9` | Música | `\n9` + canción(20) + álbum(20) + `0` + activo + estado + duración + volumen + `\n` | no implementado |
| `3` | Batería/red | `\n3` + ícono + red + texto(15) + `\n` | no implementado |

- **Hora de llamada**: `"0" + horas(1) + minutos(2) + segundos(2)`, p. ej. `000105`. La app lo actualiza cada segundo.
- **Volumen** (carácter, % de volumen de llamada): 1-5 `d`, 6-10 `e`, 11-15 `f`, 16-40 `g`, 41-50 `h`, 51-60 `i`,
  61-70 `j`, 71-80 `k`, 81-90 `l`, 91-95 `m`, 96-100 `n`, 0 `d`.

### Navegación: 17 caracteres tras el tipo
```
"1" + DIR + DIST(5) + UNIDAD + HH + AP + MM + "M" + SALIDA(2) + GPS
```
- `DIR`: letra de la maniobra (**minúscula** si faltan ≤200 m y la unidad es metros; mayúscula en otro caso).
- `DIST`: distancia con ceros a la izquierda hasta 5 caracteres (se corta a 5). `>999 m` => km con 1 decimal
  (entero si es exacto, p. ej. `012.3`); si no, metros enteros (`00250`).
- `UNIDAD`: `1` = metros, `k` = km, `2` = millas.
- `HH AP MM`: hora de llegada en 12 h. Si h>12: h-12 y `P`; si h==12: `P`; en otro caso `A` (la hora 0 queda `00`+`A`, igual que la app).
- `SALIDA`: número de salida de la glorieta en 2 dígitos (`01` por defecto).
- `GPS`: `0` ok, `1` señal GPS perdida.
- Ejemplo: giro a la izquierda a 250 m, llegada 14:35 (2:35 PM), sin glorieta, GPS ok → `\n1I00250102P35M010\n`
  (`1` `I` `00250` `1` `02` `P` `35` `M` `01` `0`).

Letras de maniobra: `I` izq, `J` der, `C` ligera izq, `D` ligera der, `E` cerrada izq, `F` cerrada der, `G` recto,
`V` incorporarse, `Z` mantener izq, `X` mantener der, `K` rampa izq, `L` rampa der, `U` glorieta izq,
`N` glorieta der, `O` vuelta en U izq, `P` vuelta en U der, `Q` bifurcación izq, `R` bifurcación der,
`H` viaje completo, `B` ruta equivocada, `Y` ferry, `T` ferry-tren.

## 4. Moto -> teléfono (TX, NOTIFY): botones del manubrio
El código del evento es el **byte `datos[2]`**:

| Byte | Acción en la app oficial |
|---|---|
| `10` | contestar llamada |
| `15` | colgar |
| `35` (`#`) | reproducir / pausar música |
| `(` / `-` | siguiente / anterior |
| `7` / `<` | subir / bajar volumen de llamada |
| `A` / `F` | subir / bajar volumen multimedia |
| `2` | silenciar multimedia |

Implementado en `PhoneBridge.onBike`. La moto no emite datos por sí sola al mover otros controles.

## 5. Pendiente de confirmar en la moto
- Cómo se ven en el tablero los mensajes `7` (llamada activa/saliente) y la navegación `1`.
- Cómo limpia el tablero la navegación al cancelar (se envía `H` con distancia 0).
- Mensajes de música (`9`) y batería/red (`3`).

## Variante "con música" (clusters con función de música)

Algunos tableros (como el de la Hunk 250R según las pruebas) usan una variante:

- **Navegación**: `a`/`p` en minúscula, `m` en minúscula en lugar de `M`, y después del indicador GPS
  se añade `~~~~~` `~` `~~~~` `~` `04` + nombre de la calle. Si no hay GPS el paquete termina en el indicador.
- **Llamada entrante**: `\n7` + nombre(18, relleno `~`) + `1` + 18×`~` + `0` + 6×`~` + `d\n`.
- **Música**: `\n9` + título(20) + artista(20) + `0` + activo(1) + estado(0=reproduciendo, 1=pausa) + `d` + volumen.
- **Eventos del manubrio**: `data[2]` = 10 contestar, 15 colgar, 35 play/pausa, `(` siguiente,
  `-` anterior, `A` subir volumen, `F` bajar volumen, `2` silencio.

La app permite elegir el tipo en Ajustes, Tipo de tablero.

## Avisos de mensaje (decisión de la app, no del protocolo)

El protocolo solo define un conteo de mensajes sin leer (`\n60N`). Para mostrar quién escribe y el texto
la app tiene tres modos (Ajustes): conteo solo, pantalla de música (título/artista) o pantalla de llamada
(sale sobre cualquier pantalla, pero muestra el dibujo de llamada del tablero). Pasado el tiempo elegido
se manda `noCall` y se reenvía la ruta o la música para restaurar la pantalla anterior.

## Notas de la versión 0.6

- No existe un tipo de mensaje de texto para notificaciones (los tipos conocidos son 1, 2, 3, 5, 60, 7 y 9). Los avisos
  de mensaje se muestran reutilizando la pantalla de música (título/artista con desplazamiento) o la de llamada.
- El círculo del manubrio solo manda eventos (código 10) cuando el tablero está en la pantalla de llamada; en otras
  pantallas puede no mandar nada. Por eso el modo volumen acepta cualquier botón aprendido (Ajustes, Botones del manubrio).
- Con una llamada sonando, cualquier botón distinto de atrás (15) contesta; atrás rechaza.
- Navegación fuera de ruta: se recalcula con OSRM; sin internet se guía de vuelta al punto más cercano de la ruta
  (flecha y distancia) y se reintenta cada 5 s.
