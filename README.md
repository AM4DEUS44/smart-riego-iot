# Smart Riego IoT 3.0

Aplicación Android escrita en Kotlin, con interfaz Jetpack Compose y Material 3.
Mantiene las cinco pantallas y usa el mismo Arduino UNO, HC-05 y protocolo de
Smart Riego 2.0. Si el Arduino ya responde a los botones de la versión 2.0,
no necesitas volver a cargar el firmware.

## Configurar Firebase

1. En la consola de Firebase, registra una app Android con el paquete
   `cl.smartriego.app`. Puedes usar el proyecto de tu evaluación si ya existe.
2. En Authentication, habilita Correo electrónico/contraseña. El registro envía
   un enlace de verificación. Abre ese enlace y después inicia sesión.
3. Crea Realtime Database en modo bloqueado. En **Reglas**, publica el contenido
   de `firebase/database.rules.json`. La aplicación espera que las rutas y
   las validaciones estén configuradas tal como aparecen en ese archivo.
4. Descarga `google-services.json`. En el teléfono abre **Comenzar →
   Configurar Firebase → Elegir archivo**. Si el archivo no contiene
   `firebase_url`, escribe la URL HTTPS que muestra la consola de Realtime
   Database. Importa el archivo de configuración Android, jamás una clave de
   cuenta de servicio. El APK guarda los identificadores del proyecto en el
   espacio privado de la aplicación; las contraseñas las gestiona Firebase.
5. Para habilitar Google, activa el proveedor Google en Authentication y
   añade estas huellas del APK entregado en la configuración de la app Android.
   Descarga otra vez `google-services.json` para que incluya el cliente OAuth web.
   El botón **Continuar con Google** se muestra al importar esa configuración.
   Si ya importaste la anterior, borra los datos de Smart Riego en Ajustes antes
   de importar la nueva. El historial permanece en Firebase.

   - SHA-1: `07:DD:B2:41:90:E7:3A:31:F5:1A:9C:A2:24:BC:DB:7F:19:1D:B5:F0`
   - SHA-256: `31:08:09:97:9D:37:7B:86:1F:75:67:ED:1E:DD:67:E5:BA:82:99:9C:CB:2A:B7:D5:BA:D3:FA:72:5F:12:B1:9E`

   Si instalas una compilación firmada con otro certificado desde Android Studio,
   registra las huellas de esa firma para Google. Las huellas de arriba son del APK
   de prueba que acompaña el proyecto. Para distribución usa una clave de lanzamiento propia.

## Datos y prueba de funcionamiento

Cada registro bajo `usuarios/{uid}/historial/{id}` guarda `fechaHora` como
fecha y hora del servidor en milisegundos UTC, `humedad` entre 0 y 100, `modo`,
`bombaEncendida`, `umbral` y `eventoBomba`. La pantalla muestra la fecha y hora
según la zona del teléfono. La humedad es una estimación relativa del sensor.
Se guarda una lectura inicial, otra cada minuto y registros adicionales al
cambiar la bomba, el modo o el umbral.

1. Conecta el HC-05 desde el teléfono con el Arduino. Cambia a Manual y pulsa
   Encender y Apagar. Comprueba que aparece la confirmación del Arduino y que
   el estado observado coincide con la maqueta.
2. En Historial, verifica la hora, el porcentaje, el modo y el estado.
3. En otro teléfono con la misma cuenta y proyecto Firebase, abre Por internet.
   En el primero activa **Puente por internet** y mantenlo abierto,
   conectado al HC-05 y a internet. Al enviar una orden desde el segundo,
   verifica que llega al Arduino y vuelve la confirmación. Usa fecha y hora
   automáticas en los dos teléfonos.
4. Cierra sesión y prueba con otra cuenta verificada. Su historial debe estar
   separado. Un dispositivo sin autenticación no debe tener acceso a la base.

## Por qué se usó Firebase Authentication

Firebase Authentication centraliza el registro, la verificación de correo,
la recuperación de contraseñas y los tokens de sesión. Realtime Database usa
la identidad de Firebase para limitar los datos a su dueño y sincronizarlos
entre teléfonos. Frente a SQLite, permite compartir el estado entre
dispositivos sin duplicar cuentas locales. Frente a una API MySQL propia,
reduce la infraestructura que habría que implementar y mantener para
contraseñas, sesiones, permisos y sincronización. La contrapartida es que el
primer inicio de sesión y las funciones de nube requieren internet y que
el proyecto necesita reglas y operadores responsables.

## Medidas de seguridad IoT

- La aplicación exige correo verificado para acceder a las rutas de datos y
  aplica reglas por UID con acceso denegado de forma predeterminada, validación
  de campos y caducidad de órdenes. No guarda ni registra contraseñas.
- La comunicación entre Android y Firebase usa HTTPS/TLS. Google documenta
  cifrado en tránsito y reposo para Firebase Authentication y Realtime Database.
  La app bloquea el tráfico HTTP. TLS cubre el tramo hacia Firebase.
- El enlace local usa Bluetooth clásico con dispositivos previamente vinculados.
  El HC-05 no implementa TLS de extremo a extremo. Limita el emparejamiento a
  teléfonos autorizados y cambia el PIN de fábrica si tu módulo lo permite.
- Tras la pérdida de comunicación, el Arduino limita la activación manual a
  10 segundos y la pantalla invalida las lecturas obsoletas. Alimenta el Arduino
  y la bomba con las fuentes adecuadas y comprueba la estabilidad en el montaje.
- Las medidas se documentan con referencia a las directrices ISO/IEC 27400:2022.
  Quedan pendientes la validación del montaje físico y la configuración en
  el proyecto Firebase del usuario.

Referencias oficiales:
- https://www.iso.org/standard/44373.html
- https://firebase.google.com/docs/auth/android/password-auth
- https://firebase.google.com/docs/auth/android/google-signin
- https://firebase.google.com/docs/database/security/rules-conditions
- https://firebase.google.com/support/privacy/

## Android Studio

Abre la carpeta SmartRiegoFirebase, usa Android SDK 36, Build Tools 37 y el
Gradle Wrapper incluido. Ejecuta `gradlew assembleDebug`. Opcionalmente coloca
`google-services.json` en `app/src/main/assets` para que la aplicación lo lea
al iniciar. Si no lo incluyes, utiliza el importador de la pantalla de acceso.
