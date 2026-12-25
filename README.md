# EC Audio FLOW

Aplicación Android no oficial para controlar la mezcladora Behringer FLOW 8 mediante Bluetooth Low Energy (BLE), con interfaz EC Audio oscura y acentos azul eléctrico.

## Estado actual: prototipo 0.2 en desarrollo

- Escaneo BLE por nombre anunciado y conexión GATT.
- ID de cliente persistente y flujo de emparejamiento documentado.
- Cola de escrituras BLE para evitar solapar comandos GATT.
- Faders básicos y Mute para canales y MAIN.
- Ecualizador gráfico táctil para MAIN y buses: 9 bandas con puntos arrastrables verticalmente, lectura individual en dB y frecuencia visible debajo de la curva.
- Ecualizador de canales: 4 bandas, conforme a las bandas que expone el protocolo de la FLOW 8.
- Escala gráfica de frecuencia y ganancia, de -15 a +15 dB.
- Compilación APK automática con GitHub Actions.

## Importante sobre el ecualizador

La FLOW 8 no ofrece nueve bandas paramétricas libremente sintonizables en cada canal. El protocolo BLE documentado expone:
- 4 bandas fijas para los canales de entrada: 100 Hz, 500 Hz, 2 kHz y 12 kHz.
- 9 bandas fijas para MAIN y los buses de monitor: 63 Hz, 125 Hz, 250 Hz, 500 Hz, 1 kHz, 2 kHz, 4 kHz, 8 kHz y 16 kHz.

Por eso los puntos se pueden arrastrar para ajustar la ganancia (dB), pero no mover libremente a cualquier frecuencia: el hardware no permite cambiar los centros de esas bandas mediante el protocolo conocido. La app muestra los Hz exactos para que sepas qué zona estás ajustando.

## Emparejamiento

1. Enciende la FLOW 8.
2. En la mezcladora abre MENU > PAIRING > PAIR APP y confirma.
3. En EC Audio FLOW pulsa CONECTAR.
4. Mantén el teléfono cerca de la mezcladora.

La FLOW 8 recuerda un solo cliente BLE emparejado. Emparejar EC Audio FLOW puede reemplazar el emparejamiento usado por FLOW Mix; para volver a la app oficial tendrás que emparejarla de nuevo desde la mezcladora.

## Pendiente antes de considerarla lista para directo

- Sincronizar y decodificar todos los segmentos del volcado de estado BLE.
- Medidores en tiempo real y sincronización de cambios físicos en la mezcladora.
- EQ completo, compresor, ganancia, low-cut, phantom, FX, snapshots y control de buses.
- Pruebas con una FLOW 8 física para validar cada comando y cada escala.

El proyecto es experimental. No confíes en él durante una presentación ni actives phantom power desde una versión no verificada hasta completar las pruebas con hardware real.

## Compilar

El workflow **Build EC Audio FLOW APK** genera el APK debug como artefacto de GitHub Actions. También puede compilarse con JDK 17, Android SDK 35 y Gradle 8.9.

## Protocolo

Basado en la documentación comunitaria pública de [lachyn/flow8-remote](https://github.com/lachyn/flow8-remote), especialmente `docs/ble-protocol.md`. Servicio BLE: `14839ad4-8d7e-415c-9a42-167340cf2339`; característica: `0034594a-a8e7-4b1a-a6b1-cd5243059a57`.

Proyecto independiente y no afiliado a Behringer / Music Tribe.
