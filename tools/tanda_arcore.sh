#!/bin/bash
# Uso: tanda_arcore.sh <dispositivo> <paquete> <etiqueta> <segundos> <carpeta_salida>
# Abre la app, graba logcat (app + ARCore) durante N segundos, cierra la app. No cambia nada del movil.
D=$1; P=$2; E=$3; N=$4; O=$5
mkdir -p "$O"
adb -s $D shell am force-stop $P; adb -s $D shell am force-stop com.prueba.arcore; adb -s $D shell am force-stop com.google.ar.core.examples.java.helloar
sleep 2
adb -s $D logcat -c
adb -s $D shell monkey -p $P -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
sleep $N
adb -s $D logcat -d -v time > "$O/$E.log"
adb -s $D shell am force-stop $P
