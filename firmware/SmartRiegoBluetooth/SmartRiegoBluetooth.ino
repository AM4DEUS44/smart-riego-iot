#include <SoftwareSerial.h>
#include <string.h>
#include <stdlib.h>

const byte PIN_RELE = 10;
const byte RELE_ACTIVO = HIGH;  // Cambiar a LOW si COM y NO cierran con D10 en LOW.
const byte RELE_INACTIVO = RELE_ACTIVO == HIGH ? LOW : HIGH;
const unsigned long RIEGO_MS = 10000;
const unsigned long INTERVALO_MS = 2000;

SoftwareSerial bluetooth(2, 3);  // RX, TX
bool automatico = true;
bool bomba = false;
byte umbral = 40;
unsigned long inicio = 0;
unsigned long ultimaLectura = 0;
char linea[40];
byte longitud = 0;
bool desbordado = false;

void controlarBomba(bool estado) {
  if (estado && !bomba) inicio = millis();
  bomba = estado;
  digitalWrite(PIN_RELE, estado ? RELE_ACTIVO : RELE_INACTIVO);
}

void publicar(Stream& salida, int sequedad) {
  salida.print(F("SEQUEDAD="));
  salida.print(sequedad);
  salida.print(F(";BOMBA="));
  salida.print(bomba ? 1 : 0);
  salida.print(F(";MODO="));
  salida.print(automatico ? F("AUTO") : F("MANUAL"));
  salida.print(F(";UMBRAL="));
  salida.println(umbral);
}

void publicarEstado() {
  int sequedad = map(analogRead(A0), 0, 1023, 0, 100);
  publicar(Serial, sequedad);
  publicar(bluetooth, sequedad);
}

bool procesar(char* comando) {
  if (strcmp(comando, "AUTO") == 0 || strcmp(comando, "MANUAL") == 0) {
    automatico = strcmp(comando, "AUTO") == 0;
    controlarBomba(false);
    ultimaLectura = millis();
    return true;
  }
  if (strcmp(comando, "OFF") == 0) {
    automatico = false;
    controlarBomba(false);
    return true;
  }
  if (strcmp(comando, "ON") == 0) {
    if (automatico) return false;
    controlarBomba(true);
    return true;
  }
  if (strncmp(comando, "TH=", 3) == 0 && comando[3] >= '0' && comando[3] <= '9') {
    char* fin;
    long valor = strtol(comando + 3, &fin, 10);
    if (*fin != '\0' || valor < 0 || valor > 100) return false;
    umbral = (byte)valor;
    return true;
  }
  return false;
}

void leerBluetooth() {
  for (byte i = 0; i < 48 && bluetooth.available(); ++i) {
    char caracter = (char)bluetooth.read();
    if (caracter == '\r') continue;
    if (caracter != '\n') {
      if (longitud < sizeof(linea) - 1) linea[longitud++] = caracter;
      else desbordado = true;
      continue;
    }

    linea[longitud] = '\0';
    char* separador = strchr(linea, ' ');
    if (!desbordado && separador && separador - linea == 8 &&
        strspn(linea, "0123456789ABCDEFabcdef") == 8) {
      *separador = '\0';
      bool aceptado = procesar(separador + 1);
      publicarEstado();
      bluetooth.print(F("ACK="));
      bluetooth.print(linea);
      bluetooth.print(F(";OK="));
      bluetooth.println(aceptado ? 1 : 0);
    }
    longitud = 0;
    desbordado = false;
  }
}

void setup() {
  digitalWrite(PIN_RELE, RELE_INACTIVO);
  pinMode(PIN_RELE, OUTPUT);
  Serial.begin(9600);
  bluetooth.begin(9600);
}

void loop() {
  leerBluetooth();
  unsigned long ahora = millis();
  if (bomba && ahora - inicio >= RIEGO_MS) {
    controlarBomba(false);
    ultimaLectura = ahora;
    publicarEstado();
  }

  if (ahora - ultimaLectura < INTERVALO_MS) return;
  ultimaLectura = ahora;
  int sequedad = map(analogRead(A0), 0, 1023, 0, 100);
  if (automatico && !bomba && 100 - sequedad <= umbral) controlarBomba(true);
  publicar(Serial, sequedad);
  publicar(bluetooth, sequedad);
}
