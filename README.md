# Hunk 250R – app personal (Android, BLE)

## Fase 1: Explorador BLE (este código)
Escanea, conecta a la moto, lista servicios/características, permite leer, suscribirse a notificaciones
y escribir bytes en hex. Todo queda en un registro exportable.

### Compilar
1. Instala **Android Studio** (incluye JDK y SDK): https://developer.android.com/studio
2. `File > Open` en esta carpeta, espera el sync de Gradle.
3. Conecta tu teléfono (Depuración USB activada) y pulsa Run. Mínimo Android 8.0.

### Descubrir el protocolo (lo que sigue)
1. Con el explorador: conecta a la moto, exporta el log y revisa qué UUID exponen (servicios propietarios
   suelen tener UUID largos aleatorios; los estándar son `0000xxxx-0000-1000-8000-00805f9b34fb`).
2. Captura del tráfico de la app oficial:
   - Ajustes > Opciones de desarrollador > **Activar registro de Bluetooth HCI (snoop log)**.
   - Usa la app oficial (navegación, llamada, notificación, etc.), una función a la vez y anotando la hora.
   - `adb bugreport` (o copia `btsnoop_hci.log`) y ábrelo en **Wireshark** (filtro `btatt`).
   - Ahí se ven los writes a la moto: ese es el protocolo a replicar.
3. Con los comandos conocidos se implementa la Fase 2.

### Fases siguientes
- Fase 2: navegación giro a giro hacia el tablero (según formato capturado).
- Fase 3: llamadas/SMS/notificaciones (NotificationListenerService + CallScreening).
- Fase 4: datos de la moto, estacionamiento (guardar ubicación al desconectar) e historial de viajes.

> Nota: la moto solo acepta una conexión BLE a la vez; cierra la app oficial antes de probar.
