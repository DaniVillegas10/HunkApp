# Protocolo BLE del tablero Hunk 250R (según la app Hero Global `com.hero.gbcustomer`)

Obtenido leyendo la app oficial (interoperabilidad, uso personal). Estado: **handshake verificado en la moto**;
el formato de mensajes viene del código de la app y está **sin probar** en la moto salvo donde se indique.

## 1. Servicio y características
Servicio `E837D9A2-9C49-4493-9547-8E6918A59CA8`

| Nombre en la app | UUID | Propiedad | Uso |
|---|---|---|---|
| TX | `B792A4BB-DB87-436A-9066-DB63C5FB3F00` | NOTIFY | Moto -> teléfono (datos) |
| RX | `64AECB40-849A-44F1-934F-ADDC4B316423` | WRITE_NR | Teléfono -> moto (mensajes) |
| TX_CREDITS | `36E8614B-2DED-45C1-9AD3-C9F59A01F21E` | INDICATE | Créditos que anuncia la moto |
| RX_CREDITS | `F535DD6E-7975-4ABD-9719-491E38A81179` | WRITE | Créditos que da el teléfono |

## 2. Handshake (VERIFICADO: la moto muestra el logo de conexión)
1. Conectar GATT y descubrir servicios (la moto debe estar vinculada/bond en Android).
2. `requestMtu(65)`.
3. Al cambiar MTU: activar **INDICATE** (CCCD) en TX_CREDITS.
4. Al confirmarse: activar **NOTIFY** en TX.
5. Al confirmarse: escribir **1 byte `0x0A`** en RX_CREDITS (con respuesta). Con eso la app da la conexión por establecida.
   La moto responde por TX_CREDITS con `0A`.

## 3. Envío de mensajes (teléfono -> moto)
- Se escribe en RX con **WRITE_NR (sin respuesta)**, **un mensaje a la vez** (cola; el siguiente al terminar el write anterior).
- Sin fragmentar, sin checksum. Es **texto**: `"\n" + <tipo><campos> + "\n"`.
- Codificación: UTF-8 en general; la navegación usa CP-1252 (idéntico en ASCII).
- Campos de texto se rellenan con `~` a largo fijo.

### Tipos de mensaje (primer carácter tras el `\n`)
| Tipo | Significado | Formato (según el código) |
|---|---|---|
| `2` | Llamada entrante | `\n2` + número/nombre (ASCII, máx 17) + `\n`. La app lo reenvía **cada 1 s** mientras suena |
| `7` | Llamada activa / saliente / sin llamada | `\n7` + nombre(17, rellenado `~`) + estado(1) + número(17) + `0` + hora(5) + volumen(1) + `\n`. Estado: `2` = activa, otro valor en saliente; "sin llamada": `\n7` + 17`~` + `0` + 17`~` + `0` + 5`~` + `d\n` |
| `5` | Llamadas perdidas | `\n5` + conteo en 2 dígitos + `\n` (ej. `\n503\n`) |
| `60` | SMS sin leer | `\n60` + conteo + `\n` |
| `3` | Batería / red / ícono | `\n3` + ícono(1) + red + texto(15) + `\n` |
| `9` | Música | `\n9` + canción(20,`~`) + álbum(20,`~`) + `0` + activo + estado + duración + volumen + `\n` |
| `1` | Navegación giro a giro | `\n1` + dirección + distancia(5) + unidad(`1`=m, `k`=km, `2`=mi) + ETA + AM/PM + … + `M` + salida rotonda(2 díg.) + GPS(`0` ok /`1` perdido) + `\n` (**parcial**) |

### Códigos de dirección (navegación)
`0` izq, `1` izq cerrada, `2` bifurcación izq, `3` der, `4` der cerrada, `7` recto, `11` izq (intersección),
`12` der (intersección), `13` fin izq, `14` fin der, `15` ligera izq, `16` ligera der, `17` cerrada izq,
`18` cerrada der, `20` bifurcación der, `21` mantener, `22` tomar izq, `23` curva izq, `24` tomar der,
`25` curva der, `41` retorno der, `74` rampa izq.

## 4. Moto -> teléfono (TX, NOTIFY)
El tercer carácter útil (`datos[2]`, tras un `\n` implícito) es el tipo. La app oficial:
- tipo `10`: **contestar llamada** (botón del manubrio),
- tipo `15` (turn_slight_left): **colgar** si hay llamada,
- tipo `35`: control de música (siguiente/anterior/pausa).
La moto **no** emite datos por sí sola al mover los controles generales; solo eventos como los de arriba.

## 5. Pendiente de confirmar en la moto
- Qué se ve en el tablero con cada tipo (probar con el campo de mensaje de la app).
- Si hay mensajes de inicialización (hora, etc.) además del handshake.
- Campos exactos de navegación (ETA, `str10`).
