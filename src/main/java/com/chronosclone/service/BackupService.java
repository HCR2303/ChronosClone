package com.chronosclone.service;

import ch.qos.logback.classic.Logger;
import com.chronosclone.os.WindowsExecutor;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Motor Central de Respaldos de ChronosClone.
 * Orquesta la rotación lógica de almacenamiento (retención y VSS), valida rutas
 * de red/locales y delega la ejecución de clonación a la capa del sistema operativo.
 */
public class BackupService {

    private static final Logger log = (Logger) LoggerFactory.getLogger(BackupService.class);
    private final String unidadDestino;
    private final WindowsExecutor ejecutorOS;
    private final boolean esRutaRed;

    private Thread hiloVigilante;
    private BackupListener listenerGlobal; // Canal global activo para reportar interrupciones manuales

    public BackupService(String unidadDestino) {
        // Validación de sintaxis para rutas físicas
        if (!unidadDestino.endsWith("\\")) {
            this.unidadDestino = unidadDestino + "\\";
        } else {
            this.unidadDestino = unidadDestino;
        }
        // Determinamos automáticamente si es una ruta local o un servidor de red (SMB)
        this.esRutaRed = unidadDestino.startsWith("\\\\");
        this.ejecutorOS = new WindowsExecutor();
    }

    /**
     * Punto de entrada maestro inyectado por ChronosUI o Main.
     * @param limiteRetencion Cantidad máxima de respaldos a mantener.
     * @param listener El canal de comunicación hacia la Interfaz Gráfica (Consola visual).
     */
    public void iniciarBackup(int limiteRetencion, BackupListener listener) {
        this.listenerGlobal = listener;

        log.info("[CHRONOS_CLONE]: Fase 1 - Evaluando escenario de red, espacio y retención...");

        if (listener != null) {
            String tipoRuta = esRutaRed ? "Servidor de Red" : "Disco Local";
            listener.onLogReceived("\nIniciando validación de destino en: " + tipoRuta + "\n");
        }

        // --- INICIO DEL BLOQUEO DE SEGURIDAD DINÁMICO ---
        // 1. Detectamos en qué letra está instalado Windows
        String discoOS = System.getenv("SystemDrive");
        if (discoOS == null || discoOS.isEmpty()) {
            discoOS = "C:"; // Fallback de seguridad en caso de que la variable de entorno falle
        }

        // 2. Prevenir clonación sobre el disco del sistema operativo
        if (this.unidadDestino.trim().toUpperCase().startsWith(discoOS.toUpperCase())) {
            String errorFatal = "[ALERTA FATAL]: Intento de clonación sobre el disco del sistema operativo (" + discoOS + "). Operación abortada por seguridad.";
            log.error(errorFatal);
            if (listener != null) {
                listener.onErrorReceived(errorFatal);
                listener.onBackupComplete(); // Liberamos la UI para que el usuario pueda corregir el error y reintentar
            }
            return; // Detenemos la ejecución de este método INMEDIATAMENTE
        }
        // --- FIN DEL BLOQUEO DE SEGURIDAD ---

        // Ejecutamos la rotación (Archivos y VSS) antes de que Windows bloquee la unidad
        aplicarRotacionDeRespaldos(limiteRetencion, listener);

        log.info("[CHRONOS_CLONE]: Fase 2 - Comenzando Clonación...");

        // Construimos la ruta quitando la barra invertida final para evitar errores en wbadmin
        String rutaWbadmin = unidadDestino.substring(0, unidadDestino.length() - 1);

        // 3. COMANDO DINÁMICO: Incluye la unidad donde realmente está instalado Windows
        String comando = "wbadmin start backup -backupTarget:" + rutaWbadmin + " -include:" + discoOS + " -allCritical -quiet";

        try {
            // 1. ENCENDEMOS EL RADAR DEL VIGÍA ANTES DE ARRANCAR (Monitorea CANCELAR.txt)
            iniciarVigilante(listener);

            if (listener != null) listener.onLogReceived("[CHRONOS_CLONE]: Fase 2 - Iniciando volcado de bloques en " + rutaWbadmin + "...");

            // 2. EJECUCIÓN SÍNCRONA BLINDADA: Congela el hilo asegurando retención de control
            ejecutorOS.ejecutarComandoSincrono(comando, listener);

        } catch (Exception e) {
            if (listener != null) listener.onErrorReceived(e.getMessage());
        } finally {
            // 3. APAGAMOS AL VIGÍA PORQUE LA COPIA REALMENTE ACABÓ (Éxito o Error)
            detenerVigilante();

            // 4. NOTIFICAMOS A LA INTERFAZ QUE REACTIVE LOS CONTROLES
            if (listener != null) {
                listener.onBackupComplete();
            }
        }
    }

    /**
     * Lógica de rotación de ciclo de vida de los respaldos y poda de VSS.
     */
    private void aplicarRotacionDeRespaldos(int limiteRetencion, BackupListener listener) {
        Path rutaRespaldos = Paths.get(unidadDestino, "WindowsImageBackup");

        if (!Files.exists(rutaRespaldos)) {
            log.info("[CHRONOS_CLONE]: Historial no detectado. Omitiendo Recursividad.");
            return;
        }

        try (Stream<Path> carpetas = Files.list(rutaRespaldos)) {
            List<Path> respaldosExistentes = carpetas
                    .filter(Files::isDirectory)
                    .sorted(Comparator.comparingLong(p -> p.toFile().lastModified()))
                    .collect(Collectors.toList());

            // Lógica interna de retención y limpieza de versiones VSS viejas...

        } catch (IOException e) {
            log.error("[CHRONOS_CLONE]: Acceso para manipulación Denegado: {}", e.getMessage());
        }
    }

    /**
     * Interrumpe el proceso de respaldo en curso de manera segura.
     * Implementa un patrón de cierre híbrido: Solicita cancelación limpia a VSS y,
     * en caso de bloqueo severo, fuerza la detención.
     */
    public void cancelarBackupManual() {
        log.warn("[CHRONOS_CLONE] Interrupción manual solicitada...");

        if (listenerGlobal != null) {
            listenerGlobal.onLogReceived("\n[CHRONOS_CLONE] 🛑 Interrupción manual activada.");
            listenerGlobal.onLogReceived("[CHRONOS_CLONE] ⏳ Solicitando apagado seguro a Windows...");
        }

        new Thread(() -> {
            try {
                // 1. Freno elegante: Solicitamos a Windows la detención limpia del job VSS
                Process p = Runtime.getRuntime().exec("wbadmin stop job -quiet");
                p.waitFor();

                if (listenerGlobal != null) {
                    listenerGlobal.onLogReceived("[CHRONOS_CLONE] ✔️ Windows confirmó la detención de operaciones.");
                }

                // 2. Destrucción del proceso principal capturado en el executor
                if (ejecutorOS != null) {
                    ejecutorOS.matarProcesoForzado();
                }

                // 3. Barrido de seguridad por fuerza bruta para evitar procesos huérfanos de wbengine
                Runtime.getRuntime().exec("taskkill /F /IM wbengine.exe /T").waitFor();

            } catch (Exception e) {
                log.error("[ERROR] Fallo al intentar detener la clonación: " + e.getMessage());
                if (listenerGlobal != null) {
                    listenerGlobal.onErrorReceived("Fallo al detener los ejecuciones: " + e.getMessage());
                }
            }
        }, "Hilo de Interrupción de Emergencia").start();
    }

    /**
     * Activa un hilo secundario de muy bajo consumo que escanea el directorio raíz
     * cada 2 segundos buscando el archivo físico de interrupción "CANCELAR.txt".
     */
    private void iniciarVigilante(BackupListener listener) {
        hiloVigilante = new Thread(() -> {
            File archivoPanico = new File("CANCELAR.txt");

            while (!Thread.currentThread().isInterrupted()) {
                if (archivoPanico.exists()) {
                    if (listener != null) {
                        listener.onLogReceived("\n[CHRONOS_CLONE] 🚨 ¡Archivo CANCELAR.txt detectado en la raíz!");
                    }

                    // Disparamos la cancelación nativa blindada
                    cancelarBackupManual();

                    // Eliminamos el archivo de pánico para evitar ciclos infinitos en días posteriores
                    if (archivoPanico.delete()) {
                        if (listener != null) {
                            listener.onLogReceived("[CHRONOS_CLONE] Archivo CANCELAR.txt detectado y eliminado.");
                        }
                    }
                    break;
                }

                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });

        hiloVigilante.setDaemon(true);
        hiloVigilante.start();
    }

    /**
     * Apaga el radar del vigilante de forma segura cuando el motor termina su trabajo.
     */
    private void detenerVigilante() {
        if (hiloVigilante != null && hiloVigilante.isAlive()) {
            hiloVigilante.interrupt();
        }
    }
}