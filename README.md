# Hunk 250R – app personal (Android)

Reemplazo de la app oficial (Hero Global) para el tablero de la Hunk 250R, por Bluetooth LE.
Proyecto personal, no afiliado a Hero MotoCorp.

## Qué hace
- **Moto**: conexión automática en segundo plano (servicio en primer plano), reconexión si se pierde,
  llamadas entrantes / perdidas y mensajes sin leer en el tablero, y botones del manubrio
  (contestar, colgar, música, volumen).
- **Mapa y navegación**: mapa OpenStreetMap oscuro, búsqueda de lugares, ruta con vista previa y
  navegación giro a giro (con re-ruteo) que se muestra también en el tablero. Sin claves de API.
- **Viajes y estacionamiento**: graba viajes solo mientras la moto está conectada y guarda dónde la
  dejaste cuando se apaga ("Cómo llegar" te lleva hasta ella).
- **Ajustes / diagnóstico**: permisos, interruptores y un registro Bluetooth con mensajes de prueba.

## Compilar
1. Abre la carpeta en **Android Studio** (o usa `./gradlew :app:assembleDebug` con JDK 17 y el SDK de Android 34).
2. Conecta el teléfono con depuración USB y pulsa Run.
3. La moto debe estar **vinculada** en Ajustes › Bluetooth del teléfono. En la app: *Moto › Conectar* (elige la moto la primera vez).

## Protocolo
Ver [docs/PROTOCOLO.md](docs/PROTOCOLO.md): servicio GATT, handshake, formato de mensajes y qué está verificado.

## Notas
- La moto acepta una sola conexión BLE a la vez: cierra la app oficial antes de usar esta.
- El mapa, la búsqueda y las rutas usan servidores públicos (OpenStreetMap, Nominatim, OSRM): al usarlos se envían
  las coordenadas de origen/destino a esos servicios.
- Para que Android no cierre el servicio: *Ajustes › Quitar límite de batería*.
