package com.chronosclone.os;

import ch.qos.logback.classic.Logger;
import com.chronosclone.service.BackupListener;
import com.chronosclone.utils.LogStreamReader;
import org.slf4j.LoggerFactory;

import java.io.IOException;

/**
 * WindowsExecutor aísla la interacción a bajo nivel con el sistema operativo.
 * Responsable de la ejecución segura de comandos nativos, previniendo bloqueos de memoria (deadlocks)
 * y garantizando el control absoluto de los procesos mediante PID y el botón de pánico.
 */
public class WindowsExecutor {

    private Process currentProcess;
    private static final Logger log = (Logger) LoggerFactory.getLogger(WindowsExecutor.class);

    // =========================================================================
    // 1. EJECUCIÓN ASÍNCRONA (Para tareas que corren en paralelo)
    // =========================================================================

    /**
     * Ejecuta comandos pesados sin bloquear el hilo principal.
     * Utiliza LogStreamReader en hilos separados para evitar saturar el buffer de Windows.
     */
    public void ejecutarComando(String comando, BackupListener listener) throws IOException {
        ProcessBuilder builder = new ProcessBuilder("cmd.exe", "/S", "/c", comando);
        this.currentProcess = builder.start();

        LogStreamReader infoLogger = new LogStreamReader(currentProcess.getInputStream(), false, listener);
        LogStreamReader errorLogger = new LogStreamReader(currentProcess.getErrorStream(), true, listener);
        infoLogger.start();
        errorLogger.start();

        new Thread(() -> {
            try {
                int exitCode = currentProcess.waitFor();
                if (exitCode != 0) {
                    if (listener != null) listener.onErrorReceived("PROCESO TERMINADO CON ERROR. Código de salida: " + exitCode);
                } else {
                    if (listener != null) listener.onLogReceived("PROCESO TERMINADO EXITOSAMENTE. Código de salida: " + exitCode);
                }
            } catch (InterruptedException e) {
                if (listener != null) listener.onErrorReceived("Interrupción del proceso: " + e.getMessage());
                Thread.currentThread().interrupt();
            }
        }, "Vigilante de Proceso Asíncrono").start();

        log.info("--- Proceso Asíncrono de Windows iniciado (PID: {}) ---", currentProcess.pid());
    }

    /**
     * Fuerza la terminación del proceso activo actual y todos sus subprocesos hijos.
     */
    public void matarProcesoForzado() throws IOException {
        if (this.currentProcess != null && this.currentProcess.isAlive()) {
            // /F = Forzar, /T = Terminar árbol de procesos (mata hijos como wbengine o cmd huérfanos)
            Runtime.getRuntime().exec("taskkill /F /T /PID " + this.currentProcess.pid());
            log.warn("Proceso de Windows con PID {} y su árbol cancelados por Paro de Emergencia", this.currentProcess.pid());
        }
    }

    public boolean estaCorriendo() {
        return this.currentProcess != null && this.currentProcess.isAlive();
    }

    // =========================================================================
    // 2. EJECUCIÓN SÍNCRONA (El motor principal de clonación y retención)
    // =========================================================================
    // =========================================================================
    // 2. EJECUCIÓN SÍNCRONA (El motor principal de clonación y retención)
    // =========================================================================

    /**
     * Versión simplificada: Ejecuta comandos síncronos sin requerir un listener de interfaz.
     */
    public void ejecutarComandoSincrono(String comando) {
        ejecutarComandoSincrono(comando, null);
    }



    /**
     * Ejecuta comandos bloqueantes y obliga a Java a esperar hasta que Windows termine.
     * Alimenta la variable global currentProcess para que el Botón de Pánico o el Vigía
     * puedan abortarlo en cualquier momento.
     */
    public void ejecutarComandoSincrono(String comando, BackupListener listener) {
        try {
            ProcessBuilder builder = new ProcessBuilder("cmd.exe", "/c", comando);
            builder.redirectErrorStream(true); // Fusionamos salida estándar y errores para evitar deadlocks

            // Registramos el proceso en la variable global de la clase (Crítico para la cancelación)
            this.currentProcess = builder.start();
            log.info("--- Proceso Síncrono de Windows iniciado (PID: {}) ---", currentProcess.pid());

            // Lectura en tiempo real de la consola de Windows
            try (java.util.Scanner scanner = new java.util.Scanner(this.currentProcess.getInputStream(), "UTF-8")) {
                while (scanner.hasNextLine()) {
                    String linea = scanner.nextLine();
                    if (listener != null) {
                        listener.onLogReceived(linea);
                    }
                }
            } catch (Exception parseEx) {
                // Fallback de codificación por si la consola del sistema operativo usa codificación regional antigua
                try (java.util.Scanner scannerFallback = new java.util.Scanner(this.currentProcess.getInputStream(), "IBM850")) {
                    while (scannerFallback.hasNextLine()) {
                        String linea = scannerFallback.nextLine();
                        if (listener != null) {
                            listener.onLogReceived(linea);
                        }
                    }
                }
            }

            // Candado final: Espera obligatoria a que el sistema operativo libere el proceso
            int exitCode = this.currentProcess.waitFor();
            log.info("--- Proceso Síncrono finalizado con código: {} ---", exitCode);

        } catch (InterruptedException ie) {
            log.warn("El proceso síncrono fue interrumpido externamente.");
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            if (listener != null) {
                listener.onErrorReceived("Excepción crítica en WindowsExecutor: " + e.getMessage());
            }
            log.error("Excepción en WindowsExecutor: {}", e.getMessage(), e);
        }
    }
}