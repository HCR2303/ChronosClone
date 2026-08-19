package com.chronosclone.service;

import com.chronosclone.os.WindowsExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.io.File;

public class RescueMediaService {
    private static final Logger log = LoggerFactory.getLogger(RescueMediaService.class);
    private final WindowsExecutor windowsExecutor;
    private final String CARPETA_PLANTILLA = "Entorno_ChronosClone";

    public RescueMediaService() {
        this.windowsExecutor = new WindowsExecutor();
    }

    // ===================================================================================
    // FASE 1: FABRICACIÓN DEL ENTORNO (Inyección DISM)
    // ===================================================================================

    /**
     * Reemplaza el antiguo script .bat. Extrae, monta, inyecta ChronosClone y sella el boot.wim.
     * @return boolean true si el proceso completó sin errores, false si falló.
     */
    public boolean fabricarEntornoWinPE(BackupListener listener) {
        String workspace = "C:\\HCR_Fabrica";
        String mountDir = workspace + "\\mount";
        String outputDir = System.getProperty("user.dir") + "\\" + CARPETA_PLANTILLA + "\\sources";

        try {
            if (listener != null) listener.onLogReceived("[CHRONOS_CLONE] [1/5] Destruyendo montajes fantasma...");
            windowsExecutor.ejecutarComandoSincrono("dism /Unmount-Image /MountDir:\"" + mountDir + "\" /Discard");
            windowsExecutor.ejecutarComandoSincrono("dism /Cleanup-Wim");

            crearDirectorios(workspace, mountDir, outputDir);

            if (listener != null) listener.onLogReceived("[CHRONOS_CLONE] [2/5] Extrayendo WinRE nativo con ReagentC...");
            windowsExecutor.ejecutarComandoSincrono("reagentc /disable");
            windowsExecutor.ejecutarComandoSincrono("xcopy \"C:\\Windows\\System32\\Recovery\\winre.wim\" \"" + workspace + "\\\" /H /Y /Q");
            windowsExecutor.ejecutarComandoSincrono("reagentc /enable");
            windowsExecutor.ejecutarComandoSincrono("attrib -R -H -S \"" + workspace + "\\winre.wim\"");

            if (listener != null) listener.onLogReceived("[CHRONOS_CLONE] [3/5] Montando imagen maestra (DISM)...");
            // Usamos la versión síncrona pasando el listener para que pinte los logs en vivo en la UI
            windowsExecutor.ejecutarComandoSincrono("dism /Mount-Image /ImageFile:\"" + workspace + "\\winre.wim\" /Index:1 /MountDir:\"" + mountDir + "\"", listener);

            if (listener != null) listener.onLogReceived("[CHRONOS_CLONE] [4/5] Inyectando ChronosClone (Java Portable)...");
            windowsExecutor.ejecutarComandoSincrono("mkdir \"" + mountDir + "\\HCR\"");
            windowsExecutor.ejecutarComandoSincrono("xcopy \"" + System.getProperty("user.dir") + "\\ChronosClone.exe\" \"" + mountDir + "\\HCR\\\" /Y /Q");
            windowsExecutor.ejecutarComandoSincrono("xcopy \"" + System.getProperty("user.dir") + "\\runtime\" \"" + mountDir + "\\HCR\\runtime\\\" /E /I /Y /Q");

            // Modificar el arranque
            String startnetCmd = "echo echo Iniciando Entorno de Rescate ChronosClone... > \"" + mountDir + "\\Windows\\System32\\startnet.cmd\" && " +
                    "echo X:\\HCR\\ChronosClone.exe --restore >> \"" + mountDir + "\\Windows\\System32\\startnet.cmd\"";
            windowsExecutor.ejecutarComandoSincrono(startnetCmd);

            if (listener != null) listener.onLogReceived("[CHRONOS_CLONE] [5/5] Sellando imagen maestra...");
            windowsExecutor.ejecutarComandoSincrono("dism /Unmount-Image /MountDir:\"" + mountDir + "\" /Commit", listener);

            windowsExecutor.ejecutarComandoSincrono("move /Y \"" + workspace + "\\winre.wim\" \"" + outputDir + "\\boot.wim\"");
            windowsExecutor.ejecutarComandoSincrono("rd /s /q \"" + workspace + "\"");

            if (listener != null) listener.onLogReceived("[CHRONOS_CLONE] ¡ÉXITO! Plantilla WIM generada con Java inyectado.");
            return true;

        } catch (Exception e) {
            if (listener != null) listener.onErrorReceived("Fallo crítico en inyección DISM: " + e.getMessage());
            log.error("Fallo crítico en inyección DISM", e);
            return false;
        }
    }

    // ===================================================================================
    // FASE 2: DESPLIEGUE EN LA UNIDAD DESTINO (Usado por Main y Tareas Programadas)
    // ===================================================================================

    /**
     * Crea el medio de rescate copiando la plantilla maestra al destino final.
     */
    public boolean crearCarpetaRescate(String rutaCarpetaFinal, BackupListener listener) {
        log.info("[CHRONOS_CLONE]: Iniciando despliegue del entorno de rescate...");
        if (listener != null) listener.onLogReceived("Iniciando despliegue del entorno de rescate híbrido...");

        try {
            String rutaPlantilla = System.getProperty("user.dir") + File.separator + CARPETA_PLANTILLA;
            File dirPlantilla = new File(rutaPlantilla);

            if (!dirPlantilla.exists()) {
                String errorMsg = "¡ERROR CRÍTICO! No se encontró la plantilla en: " + rutaPlantilla;
                log.error("[CHRONOS_CLONE]: {}", errorMsg);
                if (listener != null) listener.onErrorReceived(errorMsg);
                return false;
            }

            File carpetaDestino = new File(rutaCarpetaFinal);
            if (!carpetaDestino.exists() && !carpetaDestino.mkdirs()) {
                String errorMsg = "Error de permisos. No se pudo crear la carpeta de rescate en: " + rutaCarpetaFinal;
                log.error("[CHRONOS_CLONE]: {}", errorMsg);
                if (listener != null) listener.onErrorReceived(errorMsg);
                return false;
            }

            if (listener != null) listener.onLogReceived("Copiando archivos base del sistema a la unidad destino...");

            String comandoCopia = String.format("cmd.exe /c xcopy \"%s\\*\" \"%s\\\" /E /I /H /Y /Q", rutaPlantilla, rutaCarpetaFinal);

            // Como ahora ejecutamos síncrono controlado por excepciones, si falla lanzará excepción o el proceso terminará
            windowsExecutor.ejecutarComandoSincrono(comandoCopia, listener);

            log.info("[CHRONOS_CLONE]: ¡Medio de rescate desplegado con éxito en: {}!", rutaCarpetaFinal);
            if (listener != null) listener.onLogReceived("¡Medio de rescate desplegado con éxito!");
            return true;

        } catch (Exception e) {
            log.error("[CHRONOS_CLONE]: Error fatal en el despliegue de rescate:", e);
            if (listener != null) listener.onErrorReceived("Error fatal en el despliegue: " + e.getMessage());
            return false;
        }
    }

    // ===================================================================================
    // FASE 3: PREPARACIÓN FÍSICA Y BOOTLOADER (Diskpart + BcdBoot)
    // ===================================================================================

    /**
     * Reemplaza el script ".bat Fase Física".
     * Formatea la USB a FAT32, la hace activa e inyecta el sector de arranque de Windows.
     *
     * @param numeroDisco El número de disco físico (Ej. 1, 2). ¡JAMÁS DEBE SER 0!
     * @param letraDeseada La letra que se le asignará temporalmente (Ej. "X")
     * @param listener El canal de comunicación para la interfaz gráfica.
     * @return true si el proceso de formateo y booteo fue exitoso.
     */
    public boolean prepararUSBFisica(int numeroDisco, String letraDeseada, BackupListener listener) {
        // Explicación: Validación de seguridad restrictiva.
        // Protege la integridad del disco físico 0, donde comúnmente reside el sistema operativo anfitrión.
        if (numeroDisco == 0) {
            String alerta = "[ALERTA CRÍTICA]: El Disco 0 es el sistema principal. Operación DENEGADA.";
            log.error(alerta);
            if (listener != null) listener.onErrorReceived(alerta);
            return false;
        }

        // Explicación: Normalización de la variable de entrada.
        // Se eliminan caracteres especiales para evitar fallos de inyección en la línea de comandos.
        String letraLimpia = letraDeseada.replace(":\\", "").replace(":", "").trim().toUpperCase();

        try {
            if (listener != null) listener.onLogReceived(String.format("[CHRONOS_CLONE] [1/5] Iniciando formateo físico del Disco %d...", numeroDisco));

            // Explicación: Creación del archivo temporal para almacenar las instrucciones secuenciales de DiskPart.
            File scriptDiskpart = File.createTempFile("format_usb_chronos", ".txt");
            try (java.io.PrintWriter writer = new java.io.PrintWriter(
                    new java.io.OutputStreamWriter(new java.io.FileOutputStream(scriptDiskpart), java.nio.charset.StandardCharsets.UTF_8))) {

                writer.println("select disk " + numeroDisco);
                writer.println("clean");
                java.util.concurrent.TimeUnit.MILLISECONDS.sleep(3000);
                writer.println("convert mbr");
                writer.println("rescan");
                writer.println("create partition primary");
                writer.println("select partition 1");
                writer.println("active");
                writer.println("format fs=fat32 quick label=\"CHRONOS_USB\" override");
                writer.println("assign letter=" + letraLimpia);
            }

            if (listener != null) listener.onLogReceived("[CHRONOS_CLONE] [2/5] Aplicando formato universal FAT32 (Modo UEFI/BIOS)...");

            // Explicación: Ejecución síncrona del script a través del envoltorio de comandos del sistema.
            String comandoDiskpart = "diskpart /s \"" + scriptDiskpart.getAbsolutePath() + "\"";
            windowsExecutor.ejecutarComandoSincrono(comandoDiskpart, listener);
            scriptDiskpart.delete();

            if (listener != null) listener.onLogReceived("[CHRONOS_CLONE] Esperando montaje lógico en el sistema de archivos (Tiempo máximo: 60s)...");

            long tiempoInicio = System.currentTimeMillis();
            long tiempoMaximoEspera = 60000;
            File unidadUSB = new File(letraLimpia + ":\\");
            boolean usbMontada = false;

            while ((System.currentTimeMillis() - tiempoInicio) < tiempoMaximoEspera) {
                if (unidadUSB.exists() && unidadUSB.canWrite()) {
                    usbMontada = true;
                    break;
                }
                java.util.concurrent.TimeUnit.MILLISECONDS.sleep(1500);
            }

            if (!usbMontada) {
                throw new Exception("El controlador de almacenamiento excedió el tiempo máximo de respuesta (60s) para montar y habilitar la unidad " + letraLimpia + ":\\");
            }

            if (listener != null) listener.onLogReceived("[CHRONOS_CLONE] [3/5] Inyectando almacén de arranque base (BCD)...");

            String comandoBcd = String.format("bcdboot C:\\Windows /s %s: /f ALL", letraLimpia);
            windowsExecutor.ejecutarComandoSincrono(comandoBcd, listener);

            File carpetaEFI = new File(letraLimpia + ":\\EFI");
            File archivoBootmgr = new File(letraLimpia + ":\\bootmgr");

            if (!carpetaEFI.exists() && !archivoBootmgr.exists()) {
                throw new Exception("Inyección fallida. No se encontraron firmas de arranque digital o el gestor BCD en la unidad.");
            }

            // ==================== INICIO DEL BLOQUE DE TRANSFERENCIA DE CARGA ÚTIL ====================

            // ==================== INICIO DEL BLOQUE DE TRANSFERENCIA DE CARGA ÚTIL ====================

            if (listener != null) listener.onLogReceived("[CHRONOS_CLONE] [4/5] Transfiriendo contenedor del sistema operativo y aplicativo HCR desde Entorno_ChronosClone...");

            // Explicación: Paso 4.1. Definición de rutas y creación de la arquitectura de destino en la memoria USB.
            File directorioSourcesDestino = new File(letraLimpia + ":\\sources");
            File directorioHcrDestino = new File(letraLimpia + ":\\HCR");
            if (!directorioSourcesDestino.exists()) directorioSourcesDestino.mkdirs();

            // Explicación: Paso 4.2. Instanciación dinámica del directorio base generado por fabricarEntornoWinPE().
            // Se extrae la ruta del directorio de trabajo actual (user.dir) para garantizar la portabilidad del aplicativo sin depender de rutas rígidas.
            String rutaDirectorioTrabajo = System.getProperty("user.dir");
            File directorioEntornoBase = new File(rutaDirectorioTrabajo, "Entorno_ChronosClone\\sources");

            // Explicación: Paso 4.3. Mapeo de los archivos de origen vinculados a la compilación del entorno.
            // Se asume la estructura interna depositada por la ejecución previa del método fabricante.
            File wimOrigen = new File(directorioEntornoBase, "boot.wim");
            File hcrOrigen = new File(directorioEntornoBase, "HCR");

            File wimDestino = new File(directorioSourcesDestino, "boot.wim");

            // Explicación: Paso 4.4. Transferencia binaria de la imagen de Windows PE.
            if (wimOrigen.exists()) {
                if (listener != null) listener.onLogReceived("[CHRONOS_CLONE] Copiando boot.wim (Esto tomará unos minutos dependiendo del puerto USB)...");
                java.nio.file.Files.copy(wimOrigen.toPath(), wimDestino.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } else {
                // Nota Técnica: Si fabricarEntornoWinPE guarda el boot.wim dentro de una subcarpeta "sources", se debe ajustar la variable wimOrigen a: new File(directorioEntornoBase, "sources\\boot.wim")
                throw new Exception("Error Crítico: El archivo maestro boot.wim no se generó o no se encuentra en el directorio " + directorioEntornoBase.getAbsolutePath());
            }

            // Explicación: Paso 4.5. Transferencia recursiva de la aplicación ChronosClone y sus dependencias.
            if (hcrOrigen.exists() && hcrOrigen.isDirectory()) {
                if (listener != null) listener.onLogReceived("[CHRONOS_CLONE] Copiando binarios del aplicativo ChronosClone...");
                copiarDirectorioRecursivo(hcrOrigen.toPath(), directorioHcrDestino.toPath());
            } else {
                log.warn("[CHRONOS_CLONE] Advertencia: Directorio HCR de origen no encontrado en " + directorioEntornoBase.getAbsolutePath() + ". El medio será booteable, pero no contendrá la aplicación.");
            }

            // ==================== FIN DEL BLOQUE DE TRANSFERENCIA DE CARGA ÚTIL ====================

            // ==================== FIN DEL BLOQUE DE TRANSFERENCIA DE CARGA ÚTIL ====================

            // ==================== INICIO DEL BLOQUE DE REORIENTACIÓN RAMDISK ====================

            if (listener != null) listener.onLogReceived("[CHRONOS_CLONE] [5/5] Reconfigurando almacenes BCD (Legacy y UEFI) para memoria RAM...");

            File sdiOrigenPrimario = new File("C:\\Windows\\Boot\\DVD\\PCAT\\boot.sdi");
            File sdiOrigenSecundario = new File("C:\\Windows\\System32\\RemInst\\boot\\boot.sdi");
            File directorioBootDestino = new File(letraLimpia + ":\\boot");

            if (!directorioBootDestino.exists()) directorioBootDestino.mkdirs();
            File sdiDestino = new File(directorioBootDestino, "boot.sdi");

            if (!sdiDestino.exists()) {
                if (sdiOrigenPrimario.exists()) {
                    java.nio.file.Files.copy(sdiOrigenPrimario.toPath(), sdiDestino.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } else if (sdiOrigenSecundario.exists()) {
                    java.nio.file.Files.copy(sdiOrigenSecundario.toPath(), sdiDestino.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } else {
                    throw new Exception("Archivo maestro boot.sdi no localizado. Imposible estructurar entorno Ramdisk.");
                }
            }

            String[] rutasAlmacenesBcd = {
                    letraLimpia + ":\\boot\\bcd",
                    letraLimpia + ":\\EFI\\Microsoft\\Boot\\BCD"
            };

            for (String rutaBcd : rutasAlmacenesBcd) {
                File archivoBcd = new File(rutaBcd);

                if (archivoBcd.exists()) {
                    String[] comandosBcdedit = {
                            String.format("bcdedit /store %s /set {default} winpe yes", rutaBcd),
                            String.format("bcdedit /store %s /create {ramdiskoptions}", rutaBcd),
                            String.format("bcdedit /store %s /set {ramdiskoptions} ramdisksdidevice boot", rutaBcd),
                            String.format("bcdedit /store %s /set {ramdiskoptions} ramdisksdipath \\boot\\boot.sdi", rutaBcd),
                            String.format("bcdedit /store %s /set {default} device ramdisk=[boot]\\sources\\boot.wim,{ramdiskoptions}", rutaBcd),
                            String.format("bcdedit /store %s /set {default} osdevice ramdisk=[boot]\\sources\\boot.wim,{ramdiskoptions}", rutaBcd)
                    };

                    for (String comando : comandosBcdedit) {
                        windowsExecutor.ejecutarComandoSincrono(comando, listener);
                    }
                }
            }

            // ==================== INICIO DE VALIDACIÓN ESTRICTA (VERIFICACIÓN DE CAMPO) ====================

            if (listener != null) listener.onLogReceived("[CHRONOS_CLONE] [FINAL] Ejecutando validación estricta de integridad del BCD...");

            String bcdUefiPath = letraLimpia + ":\\EFI\\Microsoft\\Boot\\BCD";
            ProcessBuilder builderValidacion = new ProcessBuilder(
                    "cmd.exe", "/c", "bcdedit /store " + bcdUefiPath + " /enum all"
            );
            builderValidacion.redirectErrorStream(true);
            Process procesoValidacion = builderValidacion.start();

            java.util.Scanner scanner = new java.util.Scanner(procesoValidacion.getInputStream(), "IBM850");
            boolean validacionExitosa = false;
            StringBuilder salidaConsola = new StringBuilder();

            while (scanner.hasNextLine()) {
                String linea = scanner.nextLine();
                salidaConsola.append(linea).append("\n");
                if (linea.toLowerCase().contains("boot.wim")) {
                    validacionExitosa = true;
                }
            }
            scanner.close();
            procesoValidacion.waitFor();

            if (!validacionExitosa) {
                throw new Exception("Falló la validación estricta del BCD. El registro no contiene la ruta hacia boot.wim. Detalle del sistema: \n" + salidaConsola.toString().trim());
            }

            if (listener != null) listener.onLogReceived("[CHRONOS_CLONE] ¡ÉXITO! Medio de recuperación autónomo preparado, transferido y validado universalmente.");
            return true;

        } catch (Exception e) {
            log.error("[CHRONOS_CLONE]: Excepción atrapada durante el ciclo de formateo y configuración:", e);
            if (listener != null) listener.onErrorReceived("[ERROR SISTÉMICO] " + e.getMessage());
            return false;
        }
    }

    // ===================================================================================
    // MÉTODOS DE APOYO
    // ===================================================================================

    private void crearDirectorios(String workspace, String mountDir, String output) {
        new File(mountDir).mkdirs();
        new File(output).mkdirs();
    }

    /**
     * Traduce una letra de unidad (Ej: "E:\" o "E") a su número de disco físico en Windows.
     * Utiliza ProcessBuilder para evitar que Java rompa la sintaxis por los espacios en blanco.
     */

    public int obtenerNumeroDiscoDesdeLetra(String letra) throws Exception {
        // 1. Limpieza estricta: nos quedamos solo con la letra (ej: "E")
        String letraLimpia = letra.replace("\\", "").replace(":", "").trim().toUpperCase().substring(0, 1);

        int diskNumber = -1;
        int intentos = 3;

        for (int i = 1; i <= intentos; i++) {
            log.info("[CHRONOS_CLONE] Intento {} de {} para resolver disco de la unidad {}:", i, intentos, letraLimpia);

            // Consulta WMI universal compatible con Windows 7 en adelante
            ProcessBuilder builder = new ProcessBuilder(
                    "powershell.exe",
                    "-NoProfile",
                    "-Command",
                    "Get-WmiObject -Query \"ASSOCIATORS OF {Win32_LogicalDisk.DeviceID='" + letraLimpia + ":'} WHERE AssocClass=Win32_LogicalDiskToPartition\" | ForEach-Object { $_.DiskIndex }"
            );

            builder.redirectErrorStream(true);
            Process p = builder.start();

            try (java.util.Scanner scanner = new java.util.Scanner(p.getInputStream())) {
                if (scanner.hasNextInt()) {
                    diskNumber = scanner.nextInt();
                    log.info("[CHRONOS_CLONE] Éxito: Unidad {}: mapeada al Disco Físico {}", letraLimpia, diskNumber);
                    break;
                }
            }

            p.waitFor();

            if (i < intentos) {
                Thread.sleep(1500); // Espera inteligente para sincronización de montaje de Windows
            }
        }

        if (diskNumber == -1) {
            throw new Exception("No se pudo resolver el número de disco para la letra " + letraLimpia + " después de " + intentos + " intentos.");
        }

        return diskNumber;
    }

//    public int obtenerNumeroDiscoDesdeLetra(String letra) throws Exception {
//        // 1. Validación y Limpieza Absoluta
//        if (letra == null || letra.trim().isEmpty()) {
//            throw new IllegalArgumentException("La letra de la unidad proporcionada está vacía o es nula.");
//        }
//
//        // Tomamos ESTRICTAMENTE el primer carácter y lo convertimos a mayúscula.
//        // Ejemplos: "e" -> "E", " E:\" -> "E", "e:" -> "E"
//        String letraLimpia = letra.trim().substring(0, 1).toUpperCase();
//
//        // 2. Construcción del comando PowerShell
//        ProcessBuilder builder = new ProcessBuilder(
//                "powershell.exe",
//                "-NoProfile",
//                "-Command",
//                "(Get-Partition -DriveLetter " + letraLimpia + ").DiskNumber"
//        );
//        builder.redirectErrorStream(true);
//
//        // 3. Sistema de Reintentos (Para vencer el "Race Condition" de Windows)
//        int intentos = 0;
//        int maxIntentos = 3;
//        String ultimoError = "";
//
//        while (intentos < maxIntentos) {
//            Process proceso = builder.start();
//            java.util.Scanner scanner = new java.util.Scanner(proceso.getInputStream());
//
//            if (scanner.hasNextInt()) {
//                int numDisco = scanner.nextInt();
//                scanner.close();
//                return numDisco; // Éxito: Encontramos el número de disco
//            } else {
//                // Leemos el error que devolvió PowerShell
//                StringBuilder errorPS = new StringBuilder();
//                while (scanner.hasNextLine()) {
//                    errorPS.append(scanner.nextLine()).append(" ");
//                }
//                scanner.close();
//                ultimoError = errorPS.toString().trim();
//
//                intentos++;
//                // Si falló (probablemente porque Windows aún no monta la USB), esperamos 1.5 segundos
//                if (intentos < maxIntentos) {
//                    Thread.sleep(1500);
//                }
//            }
//        }
//
//        // Si llegamos a este punto, significa que agotó los 3 intentos y la USB realmente no existe o está dañada
//        throw new Exception("No se pudo resolver el disco para la unidad " + letraLimpia + ": después de " + maxIntentos + " intentos. Detalle OS: " + ultimoError);
//    }
    // Explicación: Método auxiliar para realizar una copia profunda (recursiva) de un directorio completo.
    // Utiliza el patrón Visitor de Java NIO para recorrer y replicar el árbol de archivos sin depender de comandos externos.
    private void copiarDirectorioRecursivo(java.nio.file.Path origen, java.nio.file.Path destino) throws java.io.IOException {
        java.nio.file.Files.walkFileTree(origen, new java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
            @Override
            public java.nio.file.FileVisitResult preVisitDirectory(java.nio.file.Path dir, java.nio.file.attribute.BasicFileAttributes attrs) throws java.io.IOException {
                java.nio.file.Path directorioDestino = destino.resolve(origen.relativize(dir));
                if (!java.nio.file.Files.exists(directorioDestino)) {
                    java.nio.file.Files.createDirectory(directorioDestino);
                }
                return java.nio.file.FileVisitResult.CONTINUE;
            }

            @Override
            public java.nio.file.FileVisitResult visitFile(java.nio.file.Path file, java.nio.file.attribute.BasicFileAttributes attrs) throws java.io.IOException {
                java.nio.file.Files.copy(file, destino.resolve(origen.relativize(file)), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                return java.nio.file.FileVisitResult.CONTINUE;
            }
        });
    }
}