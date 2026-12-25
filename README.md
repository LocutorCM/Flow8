# EC Audio FLOW

Aplicación Android no oficial para controlar la mezcladora Behringer FLOW 8. Interfaz EC Audio tipo consola digital, con dos transportes independientes:

- **Bluetooth LE (BLE):** conexión GATT y protocolo BLE de la FLOW 8 para los controles compatibles implementados en la app.
- **USB MIDI por OTG:** salida MIDI nativa de Android para los mensajes Control Change y Program Change documentados por el proyecto comunitario Flow 8 Web MIDI Control.

## Funciones integradas

### Mezcladora y canales
- Tiras para CH 1–4, CH 5/6, CH 7/8 y USB/BT.
- Faders, Mute y Solo.
- Ganancia, Low Cut, compresor y panorama en canales de entrada.
- Phantom +48 V en MIC 1 y MIC 2.
- Envíos individuales MON 1, MON 2, FX 1 y FX 2 mediante USB MIDI.
- EQ de 4 bandas de canal: 100 Hz, 500 Hz, 2 kHz y 12 kHz.
- Faders de MAIN, MON 1/2 y FX 1/2.

### Buses y efectos
- MAIN, MON 1, MON 2, FX 1 y FX 2.
- Limitador y balance MAIN por USB MIDI.
- Selección de 16 presets para cada motor FX mediante Program Change.
- Parámetros FX 1 y FX 2 por MIDI CC.
- Carga de 16 snapshots mediante Program Change.
- EQ gráfico de 9 bandas BLE para MAIN y buses cuando el protocolo BLE implementado lo permite.

### Conectividad
- Escaneo, emparejamiento y conexión BLE.
- USB MIDI nativo de Android mediante MidiManager; detección al conectar y desconectar equipos.
- Selección automática del dispositivo MIDI que se identifica como FLOW 8; si solo hay un dispositivo MIDI USB conectado, se ofrece como opción.
- BLE y USB MIDI pueden estar conectados a la vez. Cada control envía por el transporte para el que existe un mapeo conocido.
- Monitor de conexión y registro de mensajes.

## MIDI USB: límites conocidos del hardware

La integración toma como referencia las asignaciones CC/Program Change de [SpotlightKid/flow8-web-midi-control](https://github.com/SpotlightKid/flow8-web-midi-control), un proyecto comunitario MIT. Se conserva el aviso de copyright en THIRD_PARTY_NOTICES.md.

El flujo MIDI documentado es **solo de envío**: la FLOW 8 no devuelve por MIDI los valores de los controles ni el estado completo de la consola. Por ello, EC Audio FLOW no puede sincronizar automáticamente los cambios realizados con los controles físicos a través de MIDI.

El proyecto de referencia también indica que varias funciones no están disponibles por MIDI. Los EQ de MAIN/FX/MON y la recuperación del estado completo no deben presentarse como capacidades MIDI. La app mantiene el EQ gráfico de buses por BLE donde exista soporte en el protocolo implementado.

Para USB MIDI se requiere un cable/adaptador USB OTG compatible y un dispositivo Android que admita USB host y MIDI. La detección depende del nombre anunciado por el dispositivo; si el fabricante no identifica la interfaz como FLOW 8, puede ser necesario conectar únicamente la mezcladora para que la app la seleccione automáticamente.

## BLE y seguridad operativa

- Enciende la FLOW 8.
- En la mezcladora abre MENU > PAIRING > PAIR APP y confirma.
- En EC Audio FLOW pulsa CONECTAR.
- Mantén el teléfono cerca de la mezcladora.

La FLOW 8 recuerda un solo cliente BLE emparejado. Emparejar EC Audio FLOW puede reemplazar el emparejamiento usado por FLOW Mix; para volver a la app oficial tendrás que emparejarla de nuevo desde la mezcladora.

**Advertencia:** el protocolo y las escalas deben probarse con una FLOW 8 física antes de usarse en directo. No actives phantom +48 V ni cargues snapshots durante una sesión crítica sin validar primero el comportamiento. No todos los comandos BLE presentes en el prototipo están verificados por el fabricante.

## Compilar

El workflow **Build EC Audio FLOW APK** compila el APK debug mediante GitHub Actions. Requiere JDK 17, Android SDK 35 y Gradle 8.9.

## Fuentes y atribuciones

- Protocolo BLE comunitario: [lachyn/flow8-remote](https://github.com/lachyn/flow8-remote).
- Referencia de MIDI: [SpotlightKid/flow8-web-midi-control](https://github.com/SpotlightKid/flow8-web-midi-control).
- Avisos de licencia: THIRD_PARTY_NOTICES.md.

Proyecto independiente y no afiliado a Behringer / Music Tribe.
