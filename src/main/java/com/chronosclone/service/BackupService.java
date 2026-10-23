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

    // Canal técnico (Se guarda en texto plano .log y consola)
    private static final Logger log = (Logger) LoggerFactory.getLogger(BackupService.class);

    // NUEVO: Canal exclusivo para el reporte HTML del usuario final
    private static final Logger htmlLog = (Logger) LoggerFactory.getLogger("HtmlReport");

    private final String unidadDestino;
    private final WindowsExecutor ejecutorOS;
    private final boolean esRutaRed;

    private Thread hiloVigilante;
    private BackupListener listenerGlobal; // Canal global activo para reportar interrupciones manuales

    public BackupService(String unidadDestino) {
        if (!unidadDestino.endsWith("\\")) {
            this.unidadDestino = unidadDestino + "\\";
        } else {
            this.unidadDestino = unidadDestino;
        }
        this.esRutaRed = unidadDestino.startsWith("\\\\");
        this.ejecutorOS = new WindowsExecutor();
    }

    public void iniciarBackup(int limiteRetencion, BackupListener listener) {
        this.listenerGlobal = listener;

        log.info("[CHRONOS_CLONE]: Fase 1 - Evaluando escenario de red, espacio y retención...");

        if (listener != null) {
            String tipoRuta = esRutaRed ? "Servidor de Red" : "Disco Local";
            listener.onLogReceived("\nIniciando validación de destino en: " + tipoRuta + "\n");
        }

        // --- INICIO DEL BLOQUEO DE SEGURIDAD DINÁMICO ---
        String discoOS = System.getenv("SystemDrive");
        if (discoOS == null || discoOS.isEmpty()) {
            discoOS = "C:";
        }

        if (this.unidadDestino.trim().toUpperCase().startsWith(discoOS.toUpperCase())) {
            String errorFatal = "[ALERTA FATAL]: Intento de clonación sobre el disco del sistema operativo (" + discoOS + "). Operación abortada por seguridad.";
            log.error(errorFatal);
            if (listener != null) {
                listener.onErrorReceived(errorFatal);
                listener.onBackupComplete();
            }
            return;
        }
        // --- FIN DEL BLOQUEO DE SEGURIDAD ---

        aplicarRotacionDeRespaldos(limiteRetencion, listener);

        log.info("[CHRONOS_CLONE]: Fase 2 - Comenzando Clonación...");

        String rutaWbadmin = unidadDestino.substring(0, unidadDestino.length() - 1);
        String comando = "wbadmin start backup -backupTarget:" + rutaWbadmin + " -include:" + discoOS + " -allCritical -quiet";

        // Capturamos el tiempo de inicio para validar que la copia creada sea realmente nueva
        long tiempoInicio = System.currentTimeMillis();

        try {
            iniciarVigilante(listener);

            if (listener != null) listener.onLogReceived("[CHRONOS_CLONE]: Fase 2 - Iniciando volcado de bloques en " + rutaWbadmin + "...");

            // Congela el hilo asegurando retención de control
            ejecutorOS.ejecutarComandoSincrono(comando, listener);

            // 3. REGISTRO EXCLUSIVO AL HTML (Solo si terminó sin romper el hilo)
            registrarCopiaEnHTML(tiempoInicio);

        } catch (Exception e) {
            if (listener != null) listener.onErrorReceived(e.getMessage());
        } finally {
            detenerVigilante();

            if (listener != null) {
                listener.onBackupComplete();
            }
        }
    }

    /**
     * Escanea el directorio de WindowsImageBackup de esta máquina específica,
     * cuenta el número de copia actual, extrae su nombre y lo envía EXCLUSIVAMENTE al reporte HTML.
     */
    private void registrarCopiaEnHTML(long tiempoInicio) {
        try {
            // Wbadmin guarda las copias bajo el nombre de la máquina
            String nombreMaquina = System.getenv("COMPUTERNAME");
            if (nombreMaquina == null || nombreMaquina.isEmpty()) {
                nombreMaquina = "Unknown";
            }

            Path rutaMaquina = Paths.get(unidadDestino, "WindowsImageBackup", nombreMaquina);

            if (!Files.exists(rutaMaquina)) {
                log.warn("[CHRONOS_CLONE]: Wbadmin no generó el directorio esperado en {}", rutaMaquina);
                return;
            }

            try (Stream<Path> carpetas = Files.list(rutaMaquina)) {
                List<Path> copias = carpetas
                        .filter(Files::isDirectory)
                        .filter(p -> p.getFileName().toString().startsWith("Backup"))
                        .sorted(Comparator.comparingLong(p -> p.toFile().lastModified()))
                        .collect(Collectors.toList());

                if (!copias.isEmpty()) {
                    int numeroCopia = copias.size();
                    Path ultimaCopia = copias.get(numeroCopia - 1);

                    // Validamos que la carpeta se haya creado/modificado durante esta sesión (Evita reportar copias viejas si se canceló)
                    if (ultimaCopia.toFile().lastModified() >= tiempoInicio) {
                        // Enviamos el mensaje LIMPIO directo al HTML
                        htmlLog.info("Respaldo Exitoso - Copia #{} registrada bajo el identificador: [{}]", numeroCopia, ultimaCopia.getFileName().toString());
                    } else {
                        log.warn("[CHRONOS_CLONE]: Proceso finalizado sin inyección de nuevos bloques.");
                    }
                }
            }
        } catch (IOException e) {
            log.error("[CHRONOS_CLONE]: Fallo al leer el catálogo de copias para el HTML.", e);
        }
    }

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

    public void cancelarBackupManual() {
        log.warn("[CHRONOS_CLONE] Interrupción manual solicitada...");

        if (listenerGlobal != null) {
            listenerGlobal.onLogReceived("\n[CHRONOS_CLONE] 🛑 Interrupción manual activada.");
            listenerGlobal.onLogReceived("[CHRONOS_CLONE] ⏳ Solicitando apagado seguro a Windows...");
        }

        new Thread(() -> {
            try {
                Process p = Runtime.getRuntime().exec("wbadmin stop job -quiet");
                p.waitFor();

                if (listenerGlobal != null) {
                    listenerGlobal.onLogReceived("[CHRONOS_CLONE] ✔️ Windows confirmó la detención de operaciones.");
                }

                if (ejecutorOS != null) {
                    ejecutorOS.matarProcesoForzado();
                }

                Runtime.getRuntime().exec("taskkill /F /IM wbengine.exe /T").waitFor();

            } catch (Exception e) {
                log.error("[ERROR] Fallo al intentar detener la clonación: " + e.getMessage());
                if (listenerGlobal != null) {
                    listenerGlobal.onErrorReceived("Fallo al detener los ejecuciones: " + e.getMessage());
                }
            }
        }, "Hilo de Interrupción de Emergencia").start();
    }

    private void iniciarVigilante(BackupListener listener) {
        hiloVigilante = new Thread(() -> {
            File archivoPanico = new File("CANCELAR.txt");

            while (!Thread.currentThread().isInterrupted()) {
                if (archivoPanico.exists()) {
                    if (listener != null) {
                        listener.onLogReceived("\n[CHRONOS_CLONE] 🚨 ¡Archivo CANCELAR.txt detectado en la raíz!");
                    }

                    cancelarBackupManual();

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

    private void detenerVigilante() {
        if (hiloVigilante != null && hiloVigilante.isAlive()) {
            hiloVigilante.interrupt();
        }
    }
}