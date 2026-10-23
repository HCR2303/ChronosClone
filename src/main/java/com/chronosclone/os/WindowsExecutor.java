package com.chronosclone.os;

import ch.qos.logback.classic.Logger;
import com.chronosclone.service.BackupListener;
import com.chronosclone.utils.LogStreamReader;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.util.List;

/**
 * WindowsExecutor aísla la interacción a bajo nivel con el sistema operativo.
 * Responsable de la ejecución segura de comandos nativos, previniendo bloqueos de memoria (deadlocks),
 * corrupción de comillas en cmd.exe y garantizando el control absoluto de los procesos mediante PID.
 */
public class WindowsExecutor {

    private volatile Process currentProcess;
    private static final Logger log = (Logger) LoggerFactory.getLogger(WindowsExecutor.class);
    private static final Charset CONSOLE_CHARSET = resolverCharsetConsola();

    private static Charset resolverCharsetConsola() {
        try {
            return Charset.forName("IBM850");
        } catch (Exception e) {
            return Charset.defaultCharset();
        }
    }

    // =========================================================================
    // 1. EJECUCIÓN ASÍNCRONA (Para tareas que corren en paralelo)
    // =========================================================================

    /**
     * Ejecuta comandos pesados sin bloquear el hilo principal.
     * Utiliza LogStreamReader en hilos separados para evitar saturar el buffer de Windows.
     */
    public void ejecutarComando(String comando, BackupListener listener) throws IOException {
        ProcessBuilder builder = new ProcessBuilder("cmd.exe", "/c", comando);
        this.currentProcess = builder.start();

        LogStreamReader infoLogger = new LogStreamReader(currentProcess.getInputStream(), false, listener);
        LogStreamReader errorLogger = new LogStreamReader(currentProcess.getErrorStream(), true, listener);
        infoLogger.start();
        errorLogger.start();

        new Thread(() -> {
            try {
                int exitCode = currentProcess.waitFor();
                if (exitCode != 0) {
                    if (listener != null) {
                        listener.onErrorReceived("PROCESO TERMINADO CON ERROR. Código de salida: " + exitCode);
                    }
                } else {
                    if (listener != null) {
                        listener.onLogReceived("PROCESO TERMINADO EXITOSAMENTE. Código de salida: " + exitCode);
                    }
                }
            } catch (InterruptedException e) {
                if (listener != null) {
                    listener.onErrorReceived("Interrupción del proceso: " + e.getMessage());
                }
                Thread.currentThread().interrupt();
            }
        }, "Vigilante de Proceso Asíncrono").start();

        log.info("--- Proceso Asíncrono de Windows iniciado (PID: {}) ---", currentProcess.pid());
    }

    /**
     * Fuerza la terminación del proceso activo actual y todos sus subprocesos hijos.
     */
    public void matarProcesoForzado() throws IOException {
        Process proc = this.currentProcess;
        if (proc != null && proc.isAlive()) {
            new ProcessBuilder("taskkill.exe", "/F", "/T", "/PID", String.valueOf(proc.pid())).start();
            log.warn("Proceso de Windows con PID {} y su árbol cancelados por Paro de Emergencia", proc.pid());
        }
    }

    public boolean estaCorriendo() {
        Process proc = this.currentProcess;
        return proc != null && proc.isAlive();
    }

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
        ejecutarComandoSincronoConCodigo(comando, listener);
    }

    /**
     * Ejecuta un comando síncrono devolviendo el código de salida real del proceso.
     */
    public int ejecutarComandoSincronoConCodigo(String comando, BackupListener listener) {
        try {
            ProcessBuilder builder = new ProcessBuilder("cmd.exe", "/c", comando);
            builder.redirectErrorStream(true);

            this.currentProcess = builder.start();
            log.info("--- Proceso Síncrono de Windows iniciado (PID: {}) ---", currentProcess.pid());

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(this.currentProcess.getInputStream(), CONSOLE_CHARSET))) {
                String linea;
                while ((linea = reader.readLine()) != null) {
                    if (listener != null) {
                        listener.onLogReceived(linea);
                    }
                }
            }

            int exitCode = this.currentProcess.waitFor();
            log.info("--- Proceso Síncrono finalizado con código: {} ---", exitCode);
            return exitCode;

        } catch (InterruptedException ie) {
            log.warn("El proceso síncrono fue interrumpido externamente.");
            Thread.currentThread().interrupt();
            return -1;
        } catch (Exception e) {
            if (listener != null) {
                listener.onErrorReceived("Excepción crítica en WindowsExecutor: " + e.getMessage());
            }
            log.error("Excepción en WindowsExecutor: {}", e.getMessage(), e);
            return -1;
        }
    }

    /**
     * Ejecuta un binario nativo de Windows (dism.exe, bcdedit.exe, bcdboot.exe, diskpart.exe, bootsect.exe)
     * directamente mediante una lista de argumentos sin pasar por el intérprete cmd.exe,
     * evitando que ProcessImpl y cmd.exe corrompan las comillas o rutas con espacios.
     */
    public int ejecutarProcesoDirecto(List<String> argumentos, BackupListener listener, StringBuilder salidaCapturada) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(argumentos);
        builder.redirectErrorStream(true);

        this.currentProcess = builder.start();
        log.info("--- Proceso Directo iniciado (PID: {}): {} ---", currentProcess.pid(), String.join(" ", argumentos));

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(this.currentProcess.getInputStream(), CONSOLE_CHARSET))) {
            String linea;
            while ((linea = reader.readLine()) != null) {
                if (salidaCapturada != null) {
                    salidaCapturada.append(linea).append("\n");
                }
                if (listener != null) {
                    listener.onLogReceived(linea);
                }
            }
        }

        int exitCode = this.currentProcess.waitFor();
        log.info("--- Proceso Directo finalizado con código: {} ---", exitCode);
        return exitCode;
    }
}