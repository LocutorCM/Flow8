# EC Audio FLOW

Aplicación Android no oficial para controlar la mezcladora Behringer FLOW 8 mediante Bluetooth Low Energy (BLE).

## Estado actual: prototipo 0.1
- Escaneo de FLOW 8 LE.
- Conexión GATT al servicio BLE.
- ID de cliente persistente y solicitud de emparejamiento.
- Lectura de notificaciones BLE.
- Faders MAIN y Mute iniciales.
- Compilación APK mediante GitHub Actions.

## Emparejamiento
1. Enciende la FLOW 8.
2. En la mezcladora abre MENU > PAIRING > PAIR APP y confirma.
3. En EC Audio FLOW pulsa BUSCAR FLOW 8.
4. Mantén el teléfono cerca de la mezcladora.

La FLOW 8 recuerda un solo cliente BLE emparejado. Emparejar EC Audio FLOW puede reemplazar el emparejamiento usado por FLOW Mix; para volver a la app oficial tendrás que emparejarla de nuevo desde la mezcladora.

## Limitaciones
Este prototipo todavía no es un reemplazo completo de FLOW Mix. Los faders usan el rango BLE bruto 0–255; falta incorporar calibración de escalas, sincronización completa del estado, medidores, EQ, compresor, phantom, FX, buses de monitores y snapshots. Debe probarse con hardware real antes de confiar en él durante una presentación. No actives phantom power desde una versión no verificada.

## Compilar
El workflow Build EC Audio FLOW APK compila la APK en GitHub Actions. También puede compilarse con JDK 17, Android SDK y Gradle 8.9.

## Protocolo
El transporte BLE sigue la documentación pública comunitaria de lachyn/flow8-remote, especialmente docs/ble-protocol.md. Se utiliza el servicio 14839ad4-8d7e-415c-9a42-167340cf2339, característica 0034594a-a8e7-4b1a-a6b1-cd5243059a57, checksum aditivo y emparejamiento mediante ID de cliente de 16 bytes.

Proyecto independiente y no afiliado a Behringer / Music Tribe.
