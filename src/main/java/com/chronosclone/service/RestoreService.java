package com.chronosclone.service;

import com.chronosclone.os.WindowsExecutor;
import com.chronosclone.utils.BackupConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.io.File;
import java.io.IOException;
import java.util.Scanner;

public class RestoreService implements BackupListener {
    private static final Logger log = LoggerFactory.getLogger(RestoreService.class);
    private final WindowsExecutor windowsExecutor;
    private String ultimaLineaLog = "";

    // NUEVO: Variable para guardar el puente de comunicación hacia la Interfaz Gráfica
    private BackupListener externalListener;

    public RestoreService() {
        this.windowsExecutor = new WindowsExecutor();
    }

    // =========================================================================
    // MODO 1: NÚCLEO PURO (Para uso desde UI o después de la consola)
    // =========================================================================

    /**
     * Ejecuta la restauración Bare Metal recibiendo los parámetros exactos.
     * Ideal para ser llamado desde ChronosUI o tras recolectar datos en consola.
     */
    public void ejecutarRestauracion(String versionId, String machineName, String letraDiscoRespaldo, BackupListener listener) {
        // Guardamos el listener que nos envía la interfaz gráfica (si existe)
        this.externalListener = listener;

        try {
            log.info("[CHRONOS_CLONE]: ⚙️ Iniciando Imagen en disco virgen. ESTO TOMARÁ VARIOS MINUTOS...");

            // CORRECCIÓN 1: Usamos la variable letraDiscoRespaldo correctamente
            String cmdRestauracion = String.format(BackupConstants.CMD_RESTORE_SYSRECOVERY, versionId, letraDiscoRespaldo, machineName);

            // Inyectamos 'this' para interceptar los logs aquí primero, y luego reenviarlos
            windowsExecutor.ejecutarComando(cmdRestauracion, this);

            while (windowsExecutor.estaCorriendo()) {
                Thread.sleep(2000);
            }
        } catch (Exception e) {
            log.error("[CHRONOS_CLONE]: Fallo inesperado con la restauración:", e);
            if (this.externalListener != null) {
                this.externalListener.onErrorReceived("Fallo crítico: " + e.getMessage());
            }
        }
    }

    // =========================================================================
    // MODO 2: INTERFAZ DE CONSOLA (Entorno de rescate WinPE)
    // =========================================================================

    /**
     * Inicia un asistente interactivo por consola.
     * Recolecta los datos y luego invoca el núcleo puro.
     */
    public void iniciarAsistenteInteractivo() throws IOException, InterruptedException {
        log.info("[CHRONOS_CLONE]: Iniciando Búsqueda de Unidades...");
        log.info("[CHRONOS_CLONE]: Buscando unidades con copias de seguridad locales...");

        String letraDiscoRespaldo = escanearDiscos();

        if (letraDiscoRespaldo == null) {
            log.error("[CHRONOS_CLONE]: ¡ALERTA! No se encontró ninguna carpeta 'WindowsImageBackup'.");
            log.error("[CHRONOS_CLONE]: Asegúrese de conectar el disco duro externo.");
            return;
        }

        log.info("[CHRONOS_CLONE]: 💾 ¡Disco de respaldos encontrado en la unidad {}!", letraDiscoRespaldo);
        log.info("[CHRONOS_CLONE]: Consultando catálogo maestro...");

        String cmdVersiones = String.format(BackupConstants.CMD_RESTORE_GET_VERSIONS, letraDiscoRespaldo);
        windowsExecutor.ejecutarComandoSincrono(cmdVersiones);

        Scanner scanner = new Scanner(System.in);
        String versionId = "";
        String machineName = "";

        System.out.println("\n=============================================================");
        System.out.println("                 ASISTENTE DE RECUPERACIÓN                   ");
        System.out.println("=============================================================");
        System.out.println("NOTA: En este entorno de rescate, su teclado podría estar en inglés.");
        System.out.println("Verifique bien los símbolos ( / ) y ( - ) antes de continuar.");
        System.out.println("-------------------------------------------------------------");

        while (versionId.isEmpty()) {
            System.out.println("\nEscriba el 'Identificador de versión' exacto que desea restaurar.");
            System.out.print(">> ");
            versionId = scanner.nextLine().trim();
        }

        while (machineName.isEmpty()) {
            System.out.println("\nEscriba el nombre exacto de la computadora (Machine Name).");
            System.out.print(">> ");
            machineName = scanner.nextLine().trim();
        }

        System.out.println("\n[ ⚠️ ADVERTENCIA CRÍTICA ⚠️ ]");
        System.out.println("Se FORMATEARÁ el disco duro principal de esta PC.");
        System.out.println("Se eliminaran los datos actuales por los datos de la imagen: " + versionId);
        System.out.print("\n¿Desea de PROCEDER? (Escriba 'S' para Sí): ");

        String confirmacion = scanner.nextLine().trim();

        if (!confirmacion.equalsIgnoreCase("S")) {
            log.info("[CHRONOS_CLONE]: CANCELACION de tarea. Sistema sin cambios.");
            return;
        }

        // CORRECCIÓN 2: Pasamos 'null' como listener porque estamos en la consola (no hay UI)
        ejecutarRestauracion(versionId, machineName, letraDiscoRespaldo, null);
    }

    // =========================================================================
    // HERRAMIENTAS INTERNAS Y EVENTOS
    // =========================================================================

    private String escanearDiscos() {
        for (char letra = 'C'; letra <= 'Z'; letra++) {
            String rutaPrueba = letra + ":\\WindowsImageBackup";
            File carpeta = new File(rutaPrueba);
            if (carpeta.exists() && carpeta.isDirectory()) {
                return letra + ":";
            }
        }
        return null;
    }

    @Override
    public void onLogReceived(String linea) {
        if (linea == null || linea.trim().isEmpty() || linea.equals(this.ultimaLineaLog)) return;
        this.ultimaLineaLog = linea;

        // Estandarización de prefijo para el visor de logs local
        log.info("[CHRONOS_CLONE]: {}", linea.trim());

        // CORRECCIÓN 3: Reenviamos el texto a la Interfaz Gráfica si es que existe
        if (this.externalListener != null) {
            this.externalListener.onLogReceived(linea.trim());
        }

        if (linea.toLowerCase().contains(BackupConstants.MSG_SUCCESS_ES) ||
                linea.toLowerCase().contains(BackupConstants.MSG_SUCCESS_EN)) {
            log.info("==================================================");
            log.info("  🟢 ¡RESTAURACIÓN COMPLETADA CON ÉXITO!  ");
            log.info("  Puede retirar la memoria USB y reiniciar la PC. ");
            log.info("==================================================");

            // Reenvío de mensaje de éxito final a la UI
            if (this.externalListener != null) {
                this.externalListener.onLogReceived("🟢 ¡RESTAURACIÓN COMPLETADA CON ÉXITO!");
            }
        }
    }

    @Override
    public void onErrorReceived(String error) {
        if (error != null && !error.trim().isEmpty()) {
            log.error("[CHRONOS_CLONE Error]: {}", error.trim());

            // Reenvío de error a la Interfaz Gráfica
            if (this.externalListener != null) {
                this.externalListener.onErrorReceived(error.trim());
            }
        }
    }
    @Override
    public void onBackupComplete() {
        // Módulo de restauración: No requiere lógica visual tras el cierre de wbengine
    }
}