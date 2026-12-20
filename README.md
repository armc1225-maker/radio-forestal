# Radio Forestal

Intercomunicador de voz entre teléfonos Android, sin internet ni señal celular.
Usa Nearby Connections (Bluetooth + Wi-Fi Direct). Mantén el botón para hablar.

## Cómo obtener el APK
1. Crea un repositorio nuevo en GitHub y sube todo el contenido de esta carpeta.
2. En la pestaña **Actions** se ejecuta "Compilar APK" (tarda unos 3 a 5 minutos).
3. Descarga `RadioForestal.apk` desde **Releases** (etiqueta `apk-latest`), directo desde el teléfono.
4. Instálalo permitiendo "instalar apps de orígenes desconocidos".

## Uso
- Todos los teléfonos escriben el **mismo canal** y pulsan Conectar.
- Mantén pulsado el botón verde para hablar. Suelta para escuchar.
- Chat de texto, mensajes rápidos de un toque y botón 📍 para compartir tu ubicación GPS.
- Pestaña **Radar**: tú en el centro y tus compañeros como puntos, con distancia y dirección. Usa el GPS de cada teléfono (se comparte solo cada pocos segundos, también en cadena), funciona sin internet y no lleva mapa de fondo. Con la brújula, "arriba" es hacia donde miras; toca el radar para fijar el norte arriba.
- Los mensajes se reenvían en cadena entre teléfonos (hasta 5 saltos), así llegan más lejos que el alcance directo. La voz no se reenvía.
- Al actualizar, desinstala primero la versión anterior (cada compilación se firma con una llave distinta).
- Requiere Google Play Services (casi todos los Android lo traen).
- Alcance: unos 30 a 100 m en abierto, menos entre árboles densos.
