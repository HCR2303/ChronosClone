package com.chronosclone;

import ch.qos.logback.classic.Logger;
import com.chronosclone.service.BackupListener;
import com.chronosclone.service.BackupService;
import com.chronosclone.service.RescueMediaService;
import com.chronosclone.UI.ChronosMainMenu;
import com.chronosclone.UI.ChronosSplashScreen;
// Si tienes una vista específica para restauración, impórtala aquí. Ej: import com.chronosclone.UI.RestoreUI;
import com.formdev.flatlaf.FlatDarkLaf;
import org.slf4j.LoggerFactory;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.Timer;
import javax.swing.JOptionPane;
import java.io.File;
import java.io.IOException;

/**
 * Enrutador Maestro de ChronosClone.
 * Define la vía de ejecución: Interfaz Gráfica, Modo Recuperación (WinPE) o Ejecución Silenciosa.
 */
public class Main {
    private static final Logger log = (Logger) LoggerFactory.getLogger(Main.class);

    public static void main(String[] args) throws IOException {
        System.setProperty("file.encoding", "UTF-8");
        log.info("[CHRONOS_CLONE]: Iniciando motor principal de orquestación...");

        // Variable para saber si estamos en un entorno sin pantalla (headless)
        boolean modoConsola = args.length > 0 &&
                (args[0].equalsIgnoreCase("--silent") || args[0].equalsIgnoreCase("--auto") || args[0].equalsIgnoreCase("--prepare-usb"));

        // 1. Barrera de Seguridad (Validación de Administrador Inteligente)
        if (!esAdministrador()) {
            String mensajeError = "Error Crítico: ChronosClone requiere privilegios de Administrador para operar el disco duro.";
            if (modoConsola) {
                // Si es una tarea programada, solo dejamos el log en el archivo y matamos el proceso sin bloquear la PC.
                log.error("[CHRONOS_CLONE]: " + mensajeError);
            } else {
                // Si es un humano haciendo doble clic, sí le mostramos la ventana visual.
                JOptionPane.showMessageDialog(null, mensajeError, "Acceso Denegado", JOptionPane.ERROR_MESSAGE);
            }
            System.exit(1);
        }

        // 2. Enrutador de Arquitectura Dual
        if (args.length > 0) {
            String comando = args[0].toLowerCase(); // Extraemos la orden principal

            switch (comando) {
                case "--restore":
                    // Explicación: Ruta invocada desde el entorno WinPE (startnet.cmd) en la USB booteable.
                    // Explicación: Ruta invocada desde el entorno WinPE (startnet.cmd) en la USB booteable.
                    log.info("[CHRONOS_CLONE]: Bandera --restore detectada. Iniciando Entorno de Recuperación 'Bare Metal'.");
                    SwingUtilities.invokeLater(() -> {
                        // CORRECCIÓN: UIManager con "I"
                        try { UIManager.setLookAndFeel(new FlatDarkLaf()); } catch (Exception ignored) {}

                        // NOTA: Aquí debes instanciar tu ventana de restauración específica.
                        // Ejemplo: new ChronosUI(true).setVisible(true); o new RestoreUI().setVisible(true);
                    });
                    return; // Finalizamos el main para no abrir el menú comercial // Finalizamos el main para no abrir el menú comercial

                case "--auto":
                    // Sintaxis: ChronosClone.exe --auto B:\ 5
                    if (args.length >= 3) {
                        String ruta = args[1];
                        int retencion = Integer.parseInt(args[2]);
                        log.info("[CHRONOS_CLONE]: Modo silencioso activo. Destino: " + ruta + " | Retención: " + retencion);
                        ejecutarMotorEnSegundoPlano(ruta, retencion);
                    } else {
                        log.error("[CHRONOS_CLONE]: Fallo de arranque. Faltan argumentos para el modo silencioso.");
                        System.exit(1);
                    }
                    return;

                case "--prepare-usb":
                    // Explicación: Preparación de USB mediante Consola para Administradores TI
                    // Sintaxis: ChronosClone.exe --prepare-usb 1 E
                    if (args.length == 3) {
                        log.info("[CHRONOS_CLONE]: Modo administrativo activo. Preparando medios de rescate...");
                        prepararUSBDesdeConsola(args);
                    } else {
                        log.error("[CHRONOS_CLONE]: Sintaxis incorrecta. Uso: --prepare-usb <NumDisco> <Letra>");
                        System.exit(1);
                    }
                    return;

                default:
                    log.warn("[CHRONOS_CLONE]: Comando desconocido: " + comando + ". Se procederá al entorno gráfico.");
                    break; // Rompe el switch y cae en el bloque visual
            }
        }

        // 3. Modo Manual (Interfaz Comercial)
        // No hay argumentos válidos, un usuario humano hizo doble clic en el programa.
        log.info("[CHRONOS_CLONE]: Desplegando interfaz comercial interactiva...");

        try {
            UIManager.setLookAndFeel(new FlatDarkLaf());
        } catch (Exception ex) {
            log.error("Fallo al inicializar FlatDarkLaf", ex);
        }

        SwingUtilities.invokeLater(() -> {
            ChronosSplashScreen splash = new ChronosSplashScreen();
            splash.setVisible(true);

            Timer timer = new Timer(3000, e -> {
                splash.dispose();
                new ChronosMainMenu().setVisible(true);
            });
            timer.setRepeats(false);
            timer.start();
        });
    }

    /**
     * Lógica de ejecución sin ventanas. Usado por las Tareas Programadas diarias.
     */
    private static void ejecutarMotorEnSegundoPlano(String unidadDestino, int limiteRetencion) throws IOException {
        BackupListener consoleListener = new BackupListener() {
            @Override
            public void onLogReceived(String linea) { log.info("[PROGRESO]: {}", linea); }
            @Override
            public void onErrorReceived(String error) { log.error("[ERROR OS]: {}", error); }
            @Override
            public void onBackupComplete() {}
        };

        // NOTA: Si en el futuro quieres que el backup silencioso también deje un instalador
        // portátil en el disco duro, puedes llamar a RescueMediaService aquí. De lo contrario,
        // con iniciarBackup() es suficiente.

        BackupService servicio = new BackupService(unidadDestino);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            log.info("--- [CHRONOS_CLONE]: Tarea interrumpida. Apagando motores de forma segura ---");
            servicio.cancelarBackupManual();
        }));

        Thread vigilante = new Thread(() -> {
            File botonDePanico = new File(System.getProperty("user.dir"), "CANCELAR.txt");
            while (true) {
                if (botonDePanico.exists()) {
                    servicio.cancelarBackupManual();
                    botonDePanico.delete();
                    System.exit(0);
                }
                try { Thread.sleep(2000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        });
        vigilante.setDaemon(true);
        vigilante.start();

        servicio.iniciarBackup(limiteRetencion, consoleListener);
    }

    /**
     * Orquesta el formateo agresivo de USB mediante la terminal de comandos.
     */
    private static void prepararUSBDesdeConsola(String[] args) {
        try {
            int numeroDisco = Integer.parseInt(args[1]);
            String letraUSB = args[2];

            BackupListener consoleListener = new BackupListener() {
                @Override
                public void onLogReceived(String linea) { log.info(linea); }
                @Override
                public void onErrorReceived(String error) { log.error(error); }
                @Override
                public void onBackupComplete() {}
            };

            RescueMediaService rescueService = new RescueMediaService();

            // MÉTODO UNIFICADO: prepararUSBFisica ahora hace TODO el trabajo pesado.
            // (Formatea, inyecta BCD, copia el boot.wim y HCR, y reescribe las rutas Ramdisk).
            rescueService.prepararUSBFisica(numeroDisco, letraUSB, consoleListener);

        } catch (Exception e) {
            log.error("[CHRONOS_CLONE]: Error crítico preparando la USB desde consola.", e);
        }
    }

    /**
     * Valida silenciosamente si el proceso actual cuenta con privilegios de administrador.
     */
    private static boolean esAdministrador() {
        try {
            ProcessBuilder builder = new ProcessBuilder("cmd.exe", "/c", "fltmc");
            Process process = builder.start();
            process.waitFor();
            return process.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }
}