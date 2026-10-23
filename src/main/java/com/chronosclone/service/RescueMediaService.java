package com.chronosclone.service;

import com.chronosclone.os.WindowsExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.List;
import java.util.Scanner;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Servicio encargado de la fabricación de la imagen WinPE (extracción con ReagentC,
 * inyección DISM y exportación Bootable) y de la preparación física de la memoria USB
 * (DiskPart, Bootsect, despliegue de binarios BcdBoot y construcción limpia de almacenes BCD Ramdisk).
 */
public class RescueMediaService {

    private static final Logger log = LoggerFactory.getLogger(RescueMediaService.class);
    private static final String CARPETA_PLANTILLA = "Entorno_ChronosClone";
    private static final long TAMANO_MINIMO_WIM_BYTES = 100L * 1024L * 1024L;
    private static final int BUFFER_COPIA_BYTES = 4 * 1024 * 1024;
    private static final Pattern PATRON_GUID_BCD = Pattern.compile("\\{[0-9a-fA-F\\-]{36}\\}");

    private final WindowsExecutor windowsExecutor;

    public RescueMediaService() {
        this.windowsExecutor = new WindowsExecutor();
    }

    // ===================================================================================
    // FASE 1: FABRICACIÓN DEL ENTORNO (Extracción ReagentC + Inyección DISM + Exportación)
    // ===================================================================================

    /**
     * Extrae el entorno WinRE nativo deshabilitando temporalmente ReagentC,
     * monta la imagen con DISM, inyecta ChronosClone y exporta un archivo boot.wim
     * limpio con la bandera Bootable activa, además de preparar boot.sdi y BCD en la plantilla.
     *
     * @param listener Canal de comunicación para mostrar el progreso en la interfaz gráfica.
     * @return true si el archivo boot.wim se generó y exportó sin errores, false en caso contrario.
     */
    public boolean fabricarEntornoWinPE(BackupListener listener) {
        String workspace = "C:\\HCR_Fabrica";
        String mountDir = workspace + "\\mount";
        String baseTemplateDir = System.getProperty("user.dir") + File.separator + CARPETA_PLANTILLA;
        String outputDir = baseTemplateDir + File.separator + "sources";

        try {
            if (listener != null) {
                listener.onLogReceived("[CHRONOS_CLONE] [1/5] Limpiando montajes previos y preparando espacio de trabajo...");
            }

            if (new File(mountDir, "Windows").exists()) {
                ejecutarDism(Arrays.asList("dism.exe", "/Unmount-Image", "/MountDir:" + mountDir, "/Discard"), listener, false);
                ejecutarDism(Arrays.asList("dism.exe", "/Cleanup-Wim"), listener, false);
            }

            windowsExecutor.ejecutarComandoSincrono("if exist \"" + workspace + "\" rd /s /q \"" + workspace + "\"", listener);
            crearDirectorios(workspace, mountDir, outputDir);

            File bootWimFinal = new File(outputDir, "boot.wim");
            if (bootWimFinal.exists()) {
                limpiarAtributosArchivo(bootWimFinal, listener);
                Files.deleteIfExists(bootWimFinal.toPath());
            }

            // =========================================================================
            // PASO 2: EXTRACCIÓN CON REAGENTC (/disable -> copia limpia -> /enable)
            // =========================================================================
            if (listener != null) {
                listener.onLogReceived("[CHRONOS_CLONE] [2/5] Extrayendo WinRE nativo desde la partición de recuperación (ReagentC)...");
            }

            File winreWorkspace = new File(workspace, "winre.wim");

            try {
                windowsExecutor.ejecutarProcesoDirecto(Arrays.asList("reagentc.exe", "/disable"), listener, null);

                File[] origenesWinre = {
                        new File("C:\\Windows\\System32\\Recovery\\winre.wim"),
                        new File("C:\\Recovery\\WindowsRE\\winre.wim")
                };

                for (File candidato : origenesWinre) {
                    if (candidato.exists() && candidato.length() >= TAMANO_MINIMO_WIM_BYTES) {
                        limpiarAtributosArchivo(candidato, listener);
                        Files.copy(candidato.toPath(), winreWorkspace.toPath(), StandardCopyOption.REPLACE_EXISTING);
                        break;
                    }
                }

                // Fallback con xcopy sin barra invertida antes de comillas (evita escapar la comilla de cierre en C runtime)
                if (!winreWorkspace.exists() || winreWorkspace.length() < TAMANO_MINIMO_WIM_BYTES) {
                    windowsExecutor.ejecutarProcesoDirecto(
                            Arrays.asList("xcopy.exe", "C:\\Windows\\System32\\Recovery\\winre.wim", workspace, "/H", "/Y", "/Q"),
                            listener, null
                    );
                }
                if (!winreWorkspace.exists() || winreWorkspace.length() < TAMANO_MINIMO_WIM_BYTES) {
                    windowsExecutor.ejecutarProcesoDirecto(
                            Arrays.asList("xcopy.exe", "C:\\Recovery\\WindowsRE\\winre.wim", workspace, "/H", "/Y", "/Q"),
                            listener, null
                    );
                }
            } finally {
                if (listener != null) {
                    listener.onLogReceived("[CHRONOS_CLONE] Reactivando protección WinRE del sistema anfitrión (reagentc /enable)...");
                }
                windowsExecutor.ejecutarProcesoDirecto(Arrays.asList("reagentc.exe", "/enable"), listener, null);
            }

            if (!winreWorkspace.exists() || winreWorkspace.length() < TAMANO_MINIMO_WIM_BYTES) {
                throw new Exception("No fue posible extraer winre.wim hacia " + workspace + ". Verifique permisos de Administrador.");
            }

            limpiarAtributosArchivo(winreWorkspace, listener);

            // =========================================================================
            // PASO 3: MONTAJE DE LA IMAGEN MAESTRA (DISM)
            // =========================================================================
            if (listener != null) {
                listener.onLogReceived("[CHRONOS_CLONE] [3/5] Montando imagen maestra (DISM)...");
            }
            ejecutarDism(Arrays.asList(
                    "dism.exe",
                    "/Mount-Image",
                    "/ImageFile:" + winreWorkspace.getAbsolutePath(),
                    "/Index:1",
                    "/MountDir:" + mountDir
            ), listener, true);

            File system32Montado = new File(mountDir, "Windows\\System32");
            if (!system32Montado.exists()) {
                throw new Exception("DISM no pudo montar la imagen en " + mountDir + ". Reinicie el equipo para liberar bloqueos en RAM.");
            }

            // Garantizar que winload.efi y winload.exe existan tanto en System32 como en System32\Boot dentro del WIM
            asegurarBinariosWinloadInternos(system32Montado);

            // Aprovechar la imagen montada para respaldar boot.sdi en la plantilla si existe dentro del WIM
            respaldarSdiDesdeImagenMontada(mountDir, baseTemplateDir);

            // =========================================================================
            // PASO 4: INYECCIÓN DE CHRONOSCLONE (EXE + APP + RUNTIME)
            // =========================================================================
            if (listener != null) {
                listener.onLogReceived("[CHRONOS_CLONE] [4/5] Inyectando ChronosClone (Java Portable)...");
            }
            String userDir = System.getProperty("user.dir");
            File hcrMountDir = new File(mountDir, "HCR");
            if (!hcrMountDir.exists()) {
                hcrMountDir.mkdirs();
            }

            File exeOrigen = new File(userDir, "ChronosClone.exe");
            if (exeOrigen.exists()) {
                Files.copy(exeOrigen.toPath(), new File(hcrMountDir, "ChronosClone.exe").toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            File appOrigen = new File(userDir, "app");
            if (appOrigen.exists() && appOrigen.isDirectory()) {
                copiarDirectorioRecursivo(appOrigen.toPath(), new File(hcrMountDir, "app").toPath(), true);
            }
            File runtimeOrigen = new File(userDir, "runtime");
            if (runtimeOrigen.exists() && runtimeOrigen.isDirectory()) {
                copiarDirectorioRecursivo(runtimeOrigen.toPath(), new File(hcrMountDir, "runtime").toPath(), true);
            }

            // Escritura directa y limpia de startnet.cmd en codificación ASCII estándar
            Path startnetPath = new File(system32Montado, "startnet.cmd").toPath();
            String contenidoStartnet = "@echo off\r\n"
                    + "wpeinit\r\n"
                    + "echo Iniciando Entorno de Rescate ChronosClone...\r\n"
                    + "X:\\HCR\\ChronosClone.exe --restore\r\n";
            Files.writeString(startnetPath, contenidoStartnet, StandardCharsets.US_ASCII);

            // =========================================================================
            // PASO 5: SELLADO Y EXPORTACIÓN CON BANDERA /BOOTABLE
            // =========================================================================
            if (listener != null) {
                listener.onLogReceived("[CHRONOS_CLONE] [5/5] Sellando y exportando imagen maestra como Bootable...");
            }
            ejecutarDism(Arrays.asList(
                    "dism.exe",
                    "/Unmount-Image",
                    "/MountDir:" + mountDir,
                    "/Commit"
            ), listener, true);

            if (system32Montado.exists()) {
                ejecutarDism(Arrays.asList("dism.exe", "/Unmount-Image", "/MountDir:" + mountDir, "/Discard"), listener, false);
                throw new Exception("DISM no pudo sellar los cambios (/Commit). Verifique que el antivirus no esté bloqueando " + mountDir);
            }

            // Exportamos primero dentro del workspace sin espacios y con /Bootable explícito
            File wimExportadoTemp = new File(workspace, "boot_exported.wim");
            ejecutarDism(Arrays.asList(
                    "dism.exe",
                    "/Export-Image",
                    "/SourceImageFile:" + winreWorkspace.getAbsolutePath(),
                    "/SourceIndex:1",
                    "/DestinationImageFile:" + wimExportadoTemp.getAbsolutePath(),
                    "/Compress:max",
                    "/Bootable"
            ), listener, true);

            if (!wimExportadoTemp.exists() || wimExportadoTemp.length() < TAMANO_MINIMO_WIM_BYTES) {
                throw new Exception("La exportación /Bootable de DISM no generó un archivo boot.wim válido.");
            }

            Files.move(wimExportadoTemp.toPath(), bootWimFinal.toPath(), StandardCopyOption.REPLACE_EXISTING);

            // Actualizar también boot.sdi y los almacenes BCD de la carpeta plantilla para que nunca queden corruptos
            try {
                instalarDescriptorSdiEnRuta(new File(baseTemplateDir), listener);
                reconstruirAlmacenesBcdEnRaiz(new File(baseTemplateDir), listener);
            } catch (Exception exPlantilla) {
                log.warn("No se pudieron pre-generar los almacenes BCD en la plantilla local: {}", exPlantilla.getMessage());
            }

            windowsExecutor.ejecutarComandoSincrono("if exist \"" + workspace + "\" rd /s /q \"" + workspace + "\"", listener);

            long pesoMB = bootWimFinal.length() / (1024L * 1024L);
            if (listener != null) {
                listener.onLogReceived("[CHRONOS_CLONE] ¡ÉXITO! Plantilla boot.wim (" + pesoMB + " MB) generada, compactada y marcada como Bootable.");
            }
            return true;

        } catch (Exception e) {
            if (listener != null) {
                listener.onErrorReceived("Fallo crítico en fabricación WinPE: " + e.getMessage());
            }
            log.error("Fallo crítico en fabricación WinPE", e);
            try {
                if (new File(mountDir, "Windows").exists()) {
                    ejecutarDism(Arrays.asList("dism.exe", "/Unmount-Image", "/MountDir:" + mountDir, "/Discard"), listener, false);
                }
            } catch (Exception ignored) {
            }
            return false;
        }
    }

    // ===================================================================================
    // FASE 2: DESPLIEGUE EN LA UNIDAD DESTINO (Usado por Main y RescueMediaUI)
    // ===================================================================================

    public boolean crearCarpetaRescate(String rutaCarpetaFinal, BackupListener listener) {
        log.info("[CHRONOS_CLONE]: Iniciando despliegue del entorno de rescate...");

        try {
            File carpetaDestino = new File(rutaCarpetaFinal);

            if (listener != null) {
                listener.onLogReceived("Iniciando despliegue del entorno de rescate híbrido...");
            }

            String rutaPlantilla = System.getProperty("user.dir") + File.separator + CARPETA_PLANTILLA;
            File dirPlantilla = new File(rutaPlantilla);

            if (!dirPlantilla.exists()) {
                String errorMsg = "¡ERROR CRÍTICO! No se encontró la plantilla en: " + rutaPlantilla;
                log.error("[CHRONOS_CLONE]: {}", errorMsg);
                if (listener != null) {
                    listener.onErrorReceived(errorMsg);
                }
                return false;
            }

            if (!carpetaDestino.exists() && !carpetaDestino.mkdirs()) {
                String errorMsg = "Error de permisos. No se pudo crear la carpeta de rescate en: " + rutaCarpetaFinal;
                log.error("[CHRONOS_CLONE]: {}", errorMsg);
                if (listener != null) {
                    listener.onErrorReceived(errorMsg);
                }
                return false;
            }

            if (listener != null) {
                listener.onLogReceived("Copiando archivos base del sistema a la unidad destino...");
            }
            copiarDirectorioRecursivo(dirPlantilla.toPath(), carpetaDestino.toPath(), false);

            // Asegurar siempre boot.sdi y reconstruir almacenes BCD limpios en el destino para evitar 0xc0000098
            instalarDescriptorSdiEnRuta(carpetaDestino, listener);
            reconstruirAlmacenesBcdEnRaiz(carpetaDestino, listener);

            log.info("[CHRONOS_CLONE]: ¡Medio de rescate desplegado y validado con éxito en: {}!", rutaCarpetaFinal);
            if (listener != null) {
                listener.onLogReceived("¡Medio de rescate desplegado y almacenes BCD validados con éxito!");
            }
            return true;

        } catch (Exception e) {
            log.error("[CHRONOS_CLONE]: Error fatal en el despliegue de rescate:", e);
            if (listener != null) {
                listener.onErrorReceived("Error fatal en el despliegue: " + e.getMessage());
            }
            return false;
        }
    }

    // ===================================================================================
    // FASE 3: PREPARACIÓN FÍSICA Y BOOTLOADER (DiskPart + BcdBoot + BCD Limpio Ramdisk)
    // ===================================================================================

    public boolean prepararUSBFisica(int numeroDisco, String letraDeseada, BackupListener listener) {
        if (numeroDisco == 0) {
            String alerta = "[ALERTA CRÍTICA]: El Disco 0 es el sistema principal. Operación DENEGADA.";
            log.error(alerta);
            if (listener != null) {
                listener.onErrorReceived(alerta);
            }
            return false;
        }

        String letraLimpia = letraDeseada.replace(":\\", "").replace(":", "").trim().toUpperCase().substring(0, 1);

        try {
            String rutaDirectorioTrabajo = System.getProperty("user.dir");
            File directorioPlantilla = new File(rutaDirectorioTrabajo, CARPETA_PLANTILLA);
            File directorioEntornoBase = new File(directorioPlantilla, "sources");
            File wimOrigen = new File(directorioEntornoBase, "boot.wim");

            if (!wimOrigen.exists() || wimOrigen.length() < TAMANO_MINIMO_WIM_BYTES) {
                throw new Exception("El archivo boot.wim no existe o es inválido en " + wimOrigen.getAbsolutePath() + ". Ejecute primero 'Fabricar Entorno'.");
            }

            if (listener != null) {
                listener.onLogReceived(String.format("[CHRONOS_CLONE] [1/5] Iniciando formateo físico del Disco %d...", numeroDisco));
            }

            File scriptDiskpart = File.createTempFile("format_usb_chronos", ".txt");
            try (java.io.PrintWriter writer = new java.io.PrintWriter(
                    new java.io.OutputStreamWriter(new FileOutputStream(scriptDiskpart), StandardCharsets.US_ASCII))) {

                writer.println("select disk " + numeroDisco);
                writer.println("clean");
                writer.println("convert mbr");
                writer.println("rescan");
                writer.println("create partition primary");
                writer.println("select partition 1");
                writer.println("active");
                writer.println("format fs=fat32 quick label=\"CHRONOS_USB\" override");
                writer.println("assign letter=" + letraLimpia);
                writer.println("exit");
            }

            if (listener != null) {
                listener.onLogReceived("[CHRONOS_CLONE] [2/5] Aplicando formato universal FAT32 (Modo UEFI/BIOS)...");
            }

            int codigoDiskpart = windowsExecutor.ejecutarProcesoDirecto(
                    Arrays.asList("diskpart.exe", "/s", scriptDiskpart.getAbsolutePath()),
                    listener, null
            );
            Files.deleteIfExists(scriptDiskpart.toPath());

            if (codigoDiskpart != 0) {
                throw new Exception("DiskPart devolvió un código de error (" + codigoDiskpart + ") al formatear el Disco " + numeroDisco);
            }

            if (listener != null) {
                listener.onLogReceived("[CHRONOS_CLONE] Esperando montaje lógico en el sistema de archivos (Tiempo máximo: 60s)...");
            }

            long tiempoInicio = System.currentTimeMillis();
            long tiempoMaximoEspera = 60000L;
            File unidadUSB = new File(letraLimpia + ":\\");
            boolean usbMontada = false;

            while ((System.currentTimeMillis() - tiempoInicio) < tiempoMaximoEspera) {
                if (unidadUSB.exists() && unidadUSB.canWrite()) {
                    usbMontada = true;
                    break;
                }
                TimeUnit.MILLISECONDS.sleep(1500);
            }

            if (!usbMontada) {
                throw new Exception("El controlador de almacenamiento excedió el tiempo máximo de respuesta (60s) para montar la unidad " + letraLimpia + ":\\");
            }

            // Escribir sector de arranque NT60 en MBR y PBR para compatibilidad BIOS Legacy
            windowsExecutor.ejecutarProcesoDirecto(
                    Arrays.asList("bootsect.exe", "/nt60", letraLimpia + ":", "/force", "/mbr"),
                    listener, null
            );

            if (listener != null) {
                listener.onLogReceived("[CHRONOS_CLONE] [3/5] Inyectando binarios firmados de arranque (BcdBoot)...");
            }

            int codigoBcdboot = windowsExecutor.ejecutarProcesoDirecto(
                    Arrays.asList("bcdboot.exe", "C:\\Windows", "/s", letraLimpia + ":", "/f", "ALL"),
                    listener, null
            );

            File carpetaEFI = new File(unidadUSB, "EFI");
            File archivoBootmgr = new File(unidadUSB, "bootmgr");

            if (codigoBcdboot != 0 || (!carpetaEFI.exists() && !archivoBootmgr.exists())) {
                throw new Exception("Inyección bcdboot fallida (Código " + codigoBcdboot + "). No se encontraron los gestores de arranque en la unidad.");
            }

            // ==================== TRANSFERENCIA DE CARGA ÚTIL ====================

            long tamanoMB = wimOrigen.length() / (1024L * 1024L);
            if (listener != null) {
                listener.onLogReceived("[CHRONOS_CLONE] [4/5] Transfiriendo contenedor boot.wim (" + tamanoMB + " MB) hacia la USB...");
            }

            File directorioSourcesDestino = new File(unidadUSB, "sources");
            if (!directorioSourcesDestino.exists()) {
                directorioSourcesDestino.mkdirs();
            }

            File wimDestino = new File(directorioSourcesDestino, "boot.wim");
            copiarArchivoConProgreso(wimOrigen, wimDestino, listener);

            // Copiar binarios adicionales HCR si existen en la plantilla o directorio de trabajo
            File hcrOrigenPlantilla = new File(directorioPlantilla, "HCR");
            File hcrOrigenSources = new File(directorioEntornoBase, "HCR");
            File hcrOrigenElegido = hcrOrigenPlantilla.exists() ? hcrOrigenPlantilla : hcrOrigenSources;
            if (hcrOrigenElegido.exists() && hcrOrigenElegido.isDirectory()) {
                File directorioHcrDestino = new File(unidadUSB, "HCR");
                if (listener != null) {
                    listener.onLogReceived("[CHRONOS_CLONE] Copiando binarios del aplicativo ChronosClone...");
                }
                copiarDirectorioRecursivo(hcrOrigenElegido.toPath(), directorioHcrDestino.toPath(), true);
            }

            // ==================== CONSTRUCCIÓN LIMPIA DE ALMACENES BCD RAMDISK ====================

            if (listener != null) {
                listener.onLogReceived("[CHRONOS_CLONE] [5/5] Estructurando descriptor boot.sdi y almacenes BCD limpios (Legacy y UEFI)...");
            }

            instalarDescriptorSdi(letraLimpia, listener);
            reconstruirAlmacenesBcdEnRaiz(unidadUSB, listener);

            if (listener != null) {
                listener.onLogReceived("[CHRONOS_CLONE] ¡ÉXITO! Medio de recuperación autónomo preparado, transferido y validado universalmente.");
            }
            return true;

        } catch (Exception e) {
            log.error("[CHRONOS_CLONE]: Excepción atrapada durante el ciclo de formateo y configuración:", e);
            if (listener != null) {
                listener.onErrorReceived("[ERROR SISTÉMICO] " + e.getMessage());
            }
            return false;
        }
    }

    // ===================================================================================
    // MÉTODOS DE APOYO Y ARQUITECTURA BCD
    // ===================================================================================

    private void ejecutarDism(List<String> argumentos, BackupListener listener, boolean estricto) throws Exception {
        StringBuilder salida = new StringBuilder();
        int exitCode = windowsExecutor.ejecutarProcesoDirecto(argumentos, listener, salida);
        if (estricto && exitCode != 0) {
            throw new Exception("Error en comando DISM (" + String.join(" ", argumentos) + ") [Código " + exitCode + "]: " + salida.toString().trim());
        }
    }

    private void limpiarAtributosArchivo(File archivo, BackupListener listener) {
        if (archivo != null && archivo.exists()) {
            try {
                windowsExecutor.ejecutarProcesoDirecto(
                        Arrays.asList("attrib.exe", "-R", "-H", "-S", archivo.getAbsolutePath()),
                        listener, null
                );
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * Verifica que dentro de la imagen montada existan winload.efi y winload.exe tanto en
     * \Windows\System32 como en \Windows\System32\Boot para evitar fallos 0xc0000098 por ruta.
     */
    private void asegurarBinariosWinloadInternos(File system32Montado) {
        try {
            File bootSubdir = new File(system32Montado, "Boot");
            if (!bootSubdir.exists()) {
                bootSubdir.mkdirs();
            }

            String[] binarios = {"winload.efi", "winload.exe", "winresume.efi", "winresume.exe"};
            for (String nombre : binarios) {
                File enSys32 = new File(system32Montado, nombre);
                File enBoot = new File(bootSubdir, nombre);

                if (enSys32.exists() && !enBoot.exists()) {
                    Files.copy(enSys32.toPath(), enBoot.toPath(), StandardCopyOption.REPLACE_EXISTING);
                } else if (enBoot.exists() && !enSys32.exists()) {
                    Files.copy(enBoot.toPath(), enSys32.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (Exception e) {
            log.warn("No se pudieron sincronizar copias internas de winload en la imagen montada: {}", e.getMessage());
        }
    }

    private void respaldarSdiDesdeImagenMontada(String mountDir, String baseTemplateDir) {
        try {
            File[] sdiEnWim = {
                    new File(mountDir, "Windows\\Boot\\DVD\\PCAT\\boot.sdi"),
                    new File(mountDir, "Windows\\System32\\boot.sdi")
            };
            File bootTemplateDir = new File(baseTemplateDir, "Boot");
            if (!bootTemplateDir.exists()) {
                bootTemplateDir.mkdirs();
            }
            File sdiPlantilla = new File(bootTemplateDir, "boot.sdi");
            for (File candidato : sdiEnWim) {
                if (candidato.exists() && candidato.length() > 0) {
                    Files.copy(candidato.toPath(), sdiPlantilla.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    return;
                }
            }
        } catch (Exception e) {
            log.warn("No se pudo respaldar boot.sdi desde la imagen montada: {}", e.getMessage());
        }
    }

    /**
     * Localiza e instala el descriptor de imagen de despliegue (boot.sdi) en la partición USB,
     * eliminando previamente atributos de sistema/solo lectura si el archivo ya existiera.
     */
    private void instalarDescriptorSdi(String letraLimpia, BackupListener listener) throws Exception {
        instalarDescriptorSdiEnRuta(new File(letraLimpia + ":\\"), listener);
    }

    private void instalarDescriptorSdiEnRuta(File raizDestino, BackupListener listener) throws Exception {
        String rutaPlantillaSdi = System.getProperty("user.dir") + File.separator + CARPETA_PLANTILLA + File.separator + "Boot" + File.separator + "boot.sdi";
        File[] candidatosSdi = {
                new File(rutaPlantillaSdi),
                new File("C:\\Windows\\Boot\\DVD\\PCAT\\boot.sdi"),
                new File("C:\\Windows\\Boot\\DVD\\EFI\\boot.sdi"),
                new File("C:\\Windows\\System32\\Recovery\\boot.sdi"),
                new File("C:\\Windows\\System32\\RemInst\\boot\\boot.sdi"),
                new File("C:\\Windows\\System32\\boot.sdi")
        };

        File directorioBootDestino = new File(raizDestino, "Boot");
        if (!directorioBootDestino.exists()) {
            directorioBootDestino.mkdirs();
        }

        File sdiDestino = new File(directorioBootDestino, "boot.sdi");
        if (sdiDestino.exists()) {
            limpiarAtributosArchivo(sdiDestino, listener);
        }

        for (File candidato : candidatosSdi) {
            if (candidato.exists() && candidato.length() > 0) {
                if (!candidato.getAbsolutePath().equalsIgnoreCase(sdiDestino.getAbsolutePath())) {
                    Files.copy(candidato.toPath(), sdiDestino.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                return;
            }
        }

        throw new Exception("Archivo maestro boot.sdi no localizado en el sistema anfitrión. Imposible estructurar entorno Ramdisk.");
    }

    /**
     * Reconstruye y valida todos los almacenes BCD (Legacy en \Boot\BCD y UEFI en \EFI\Microsoft\Boot\BCD y \EFI\Boot\BCD)
     * dentro de la raíz indicada.
     */
    private void reconstruirAlmacenesBcdEnRaiz(File raizDestino, BackupListener listener) throws Exception {
        String bcdLegacyPath = new File(raizDestino, "Boot\\BCD").getAbsolutePath();
        String bcdUefiPath = new File(raizDestino, "EFI\\Microsoft\\Boot\\BCD").getAbsolutePath();
        String bcdUefiFallbackPath = new File(raizDestino, "EFI\\Boot\\BCD").getAbsolutePath();

        reconstruirAlmacenBcdLimpio(bcdLegacyPath, false, listener);
        reconstruirAlmacenBcdLimpio(bcdUefiPath, true, listener);

        // Copiar también el BCD UEFI a \EFI\Boot\BCD para firmwares UEFI que buscan el BCD junto a bootx64.efi
        File archivoBcdFallback = new File(bcdUefiFallbackPath);
        File carpetaEfiBoot = archivoBcdFallback.getParentFile();
        if (!carpetaEfiBoot.exists()) {
            carpetaEfiBoot.mkdirs();
        }
        purgarArchivosBcdPrevios(archivoBcdFallback, listener);
        copiarArchivoConSync(new File(bcdUefiPath), archivoBcdFallback);

        if (listener != null) {
            listener.onLogReceived("[CHRONOS_CLONE] [FINAL] Ejecutando validación estricta de integridad en ambos almacenes BCD...");
        }

        validarAlmacenBcd(bcdLegacyPath, "winload.exe");
        validarAlmacenBcd(bcdUefiPath, "winload.efi");

        // Limpiar cualquier archivo .LOG residual que bcdedit /enum haya podido generar en la unidad FAT32
        purgarSoloLogsBcd(new File(bcdLegacyPath), listener);
        purgarSoloLogsBcd(new File(bcdUefiPath), listener);
        purgarSoloLogsBcd(archivoBcdFallback, listener);
    }

    /**
     * Elimina el archivo BCD y todos sus archivos de registro transaccional asociados (.LOG, .LOG1, .LOG2)
     * dejados por bcdboot para evitar que el gestor de arranque detecte discrepancias de números de secuencia
     * en el hive y arroje el Error 0xc0000098.
     */
    private void purgarArchivosBcdPrevios(File archivoBcd, BackupListener listener) throws IOException {
        File dirPadre = archivoBcd.getParentFile();
        if (dirPadre == null || !dirPadre.exists()) {
            return;
        }

        String nombreBase = archivoBcd.getName();
        String[] sufijos = {"", ".LOG", ".LOG1", ".LOG2", ".log", ".log1", ".log2"};
        for (String sufijo : sufijos) {
            File candidato = new File(dirPadre, nombreBase + sufijo);
            if (candidato.exists()) {
                limpiarAtributosArchivo(candidato, listener);
                Files.deleteIfExists(candidato.toPath());
            }
        }
    }

    /**
     * Elimina únicamente los archivos transaccionales .LOG/.LOG1/.LOG2 asociados al BCD sin borrar el propio archivo BCD.
     */
    private void purgarSoloLogsBcd(File archivoBcd, BackupListener listener) {
        File dirPadre = archivoBcd.getParentFile();
        if (dirPadre == null || !dirPadre.exists()) {
            return;
        }

        String nombreBase = archivoBcd.getName();
        String[] sufijos = {".LOG", ".LOG1", ".LOG2", ".log", ".log1", ".log2"};
        for (String sufijo : sufijos) {
            File candidato = new File(dirPadre, nombreBase + sufijo);
            if (candidato.exists()) {
                limpiarAtributosArchivo(candidato, listener);
                try {
                    Files.deleteIfExists(candidato.toPath());
                } catch (IOException ignored) {
                }
            }
        }
    }

    /**
     * Construye desde cero un almacén BCD dedicado a la carga en RAMDisk de WinPE/WinRE en un archivo
     * temporal local (donde cada comando bcdedit descarga limpiamente el hive al terminar su proceso)
     * y copia con sincronización física a disco el hive resultante hacia la ruta final, evitando
     * el uso de 'bcdedit /export' (que solo aplica al BCD del sistema) y previniendo el Error 0xc0000098.
     *
     * @param rutaBcd  Ruta absoluta hacia el archivo BCD destino.
     * @param esUefi   true para configurar winload.efi (UEFI), false para winload.exe (BIOS Legacy).
     * @param listener Listener de eventos de consola.
     */
    private void reconstruirAlmacenBcdLimpio(String rutaBcd, boolean esUefi, BackupListener listener) throws Exception {
        File archivoBcdFinal = new File(rutaBcd);
        File directorioPadre = archivoBcdFinal.getParentFile();
        if (!directorioPadre.exists()) {
            directorioPadre.mkdirs();
        }

        purgarArchivosBcdPrevios(archivoBcdFinal, listener);

        // Construimos el hive en un archivo temporal local en NTFS para evitar logs transaccionales sucios en FAT32
        File tempBcd = File.createTempFile("chronos_bcd_" + (esUefi ? "uefi_" : "bios_"), ".tmp");
        String rutaTemp = tempBcd.getAbsolutePath();
        Files.deleteIfExists(tempBcd.toPath());

        try {
            // 1. Crear almacén BCD virgen
            ejecutarBcdeditArgumentos("bcdedit.exe", "/createstore", rutaTemp);

            // 2. Crear y configurar el descriptor {ramdiskoptions}
            ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaTemp, "/create", "{ramdiskoptions}", "/d", "Ramdisk Options");
            ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaTemp, "/set", "{ramdiskoptions}", "ramdisksdidevice", "boot");
            ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaTemp, "/set", "{ramdiskoptions}", "ramdisksdipath", "\\Boot\\boot.sdi");

            // 3. Crear objetos de configuración global heredables requeridos por bootmgfw.efi / winload
            crearObjetoBcdOpcional(rutaTemp, "{dbgsettings}", "Debugger Settings");
            ejecutarBcdeditOpcional(rutaTemp, "/set", "{dbgsettings}", "debugtype", "Serial");
            ejecutarBcdeditOpcional(rutaTemp, "/set", "{dbgsettings}", "debugport", "1");
            ejecutarBcdeditOpcional(rutaTemp, "/set", "{dbgsettings}", "baudrate", "115200");

            crearObjetoBcdOpcional(rutaTemp, "{emssettings}", "EMS Settings");
            ejecutarBcdeditOpcional(rutaTemp, "/set", "{emssettings}", "bootems", "Yes");

            crearObjetoBcdOpcional(rutaTemp, "{badmemory}", "RAM Defects");

            crearObjetoBcdOpcional(rutaTemp, "{globalsettings}", "Global Settings");
            ejecutarBcdeditOpcional(rutaTemp, "/set", "{globalsettings}", "inherit", "{dbgsettings}", "{emssettings}", "{badmemory}");

            crearObjetoBcdOpcional(rutaTemp, "{bootloadersettings}", "Boot Loader Settings");
            ejecutarBcdeditOpcional(rutaTemp, "/set", "{bootloadersettings}", "inherit", "{globalsettings}");

            // 4. Crear y configurar el gestor de arranque {bootmgr}
            ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaTemp, "/create", "{bootmgr}", "/d", "Windows Boot Manager");
            ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaTemp, "/set", "{bootmgr}", "device", "boot");
            if (esUefi) {
                ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaTemp, "/set", "{bootmgr}", "path", "\\EFI\\Microsoft\\Boot\\bootmgfw.efi");
            }
            ejecutarBcdeditOpcional(rutaTemp, "/set", "{bootmgr}", "inherit", "{globalsettings}");
            ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaTemp, "/set", "{bootmgr}", "timeout", "1");

            // 5. Crear entrada osloader limpia y capturar el GUID generado
            String salidaCreacion = ejecutarBcdeditArgumentos(
                    "bcdedit.exe", "/store", rutaTemp, "/create", "/d", "ChronosClone Recovery Environment", "/application", "osloader"
            );
            String guidCargador = extraerGuidDesdeSalida(salidaCreacion);

            String rutaWinload = esUefi ? "\\Windows\\System32\\Boot\\winload.efi" : "\\Windows\\System32\\Boot\\winload.exe";

            ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaTemp, "/set", guidCargador, "device", "ramdisk=[boot]\\sources\\boot.wim,{ramdiskoptions}");
            ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaTemp, "/set", guidCargador, "osdevice", "ramdisk=[boot]\\sources\\boot.wim,{ramdiskoptions}");
            ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaTemp, "/set", guidCargador, "path", rutaWinload);
            ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaTemp, "/set", guidCargador, "systemroot", "\\Windows");
            ejecutarBcdeditOpcional(rutaTemp, "/set", guidCargador, "inherit", "{bootloadersettings}");
            ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaTemp, "/set", guidCargador, "detecthal", "Yes");
            ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaTemp, "/set", guidCargador, "winpe", "Yes");
            ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaTemp, "/set", guidCargador, "nx", "OptIn");

            // 6. Vincular la entrada creada como predeterminada en {bootmgr}
            ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaTemp, "/default", guidCargador);
            ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaTemp, "/displayorder", guidCargador, "/addfirst");

            // 7. Transferir el hive ya cerrado y descargado por bcdedit hacia la ruta destino con sincronización a disco
            copiarArchivoConSync(tempBcd, archivoBcdFinal);

        } finally {
            purgarArchivosBcdPrevios(tempBcd, null);
        }
    }

    private void copiarArchivoConSync(File origen, File destino) throws IOException {
        try (FileInputStream fis = new FileInputStream(origen);
             FileOutputStream fos = new FileOutputStream(destino)) {
            byte[] buffer = new byte[64 * 1024];
            int leidos;
            while ((leidos = fis.read(buffer)) != -1) {
                fos.write(buffer, 0, leidos);
            }
            fos.flush();
            fos.getFD().sync();
        }
    }

    private void crearObjetoBcdOpcional(String rutaStore, String idObjeto, String descripcion) {
        try {
            ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaStore, "/create", idObjeto, "/d", descripcion);
        } catch (Exception ignored) {
        }
    }

    private void ejecutarBcdeditOpcional(String rutaStore, String... parametrosExtra) {
        try {
            String[] cmd = new String[3 + parametrosExtra.length];
            cmd[0] = "bcdedit.exe";
            cmd[1] = "/store";
            cmd[2] = rutaStore;
            System.arraycopy(parametrosExtra, 0, cmd, 3, parametrosExtra.length);
            ejecutarBcdeditArgumentos(cmd);
        } catch (Exception ignored) {
        }
    }

    /**
     * Ejecuta bcdedit.exe directamente pasando cada argumento de forma nativa a CreateProcessW
     * sin pasar por cmd.exe /c, evitando errores de escapado de comillas.
     */
    private String ejecutarBcdeditArgumentos(String... argumentos) throws Exception {
        StringBuilder salida = new StringBuilder();
        int exitCode = windowsExecutor.ejecutarProcesoDirecto(Arrays.asList(argumentos), null, salida);
        if (exitCode != 0) {
            throw new Exception("Error al ejecutar [" + String.join(" ", argumentos) + "] (Código " + exitCode + "): " + salida.toString().trim());
        }
        return salida.toString();
    }

    /**
     * Extrae el identificador único {GUID} devuelto por bcdedit /create independientemente del idioma del SO.
     */
    private String extraerGuidDesdeSalida(String salidaConsola) throws Exception {
        Matcher matcher = PATRON_GUID_BCD.matcher(salidaConsola);
        if (matcher.find()) {
            return matcher.group(0);
        }
        throw new Exception("No se pudo extraer el GUID del cargador de arranque desde la salida de bcdedit: " + salidaConsola.trim());
    }

    /**
     * Verifica que el almacén BCD contenga tanto la referencia a boot.wim y boot.sdi como el cargador winload esperado,
     * y que ningún dispositivo haya quedado como 'unknown'.
     */
    private void validarAlmacenBcd(String rutaBcd, String winloadEsperado) throws Exception {
        String salidaEnum = ejecutarBcdeditArgumentos("bcdedit.exe", "/store", rutaBcd, "/enum", "all");
        String salidaMinusculas = salidaEnum.toLowerCase();

        if (!salidaMinusculas.contains("boot.wim")
                || !salidaMinusculas.contains("boot.sdi")
                || !salidaMinusculas.contains(winloadEsperado.toLowerCase())
                || salidaMinusculas.contains("unknown")) {
            throw new Exception("Falló la validación estricta del BCD en " + rutaBcd + ". Detalle:\n" + salidaEnum.trim());
        }
    }

    private void crearDirectorios(String workspace, String mountDir, String output) {
        new File(workspace).mkdirs();
        new File(mountDir).mkdirs();
        new File(output).mkdirs();
    }

    private void copiarArchivoConProgreso(File origen, File destino, BackupListener listener) throws IOException {
        long totalBytes = origen.length();
        long bytesCopiados = 0L;
        int ultimoPorcentajeReportado = 0;
        byte[] buffer = new byte[BUFFER_COPIA_BYTES];

        try (FileInputStream fis = new FileInputStream(origen);
             FileOutputStream fos = new FileOutputStream(destino)) {

            int leidos;
            while ((leidos = fis.read(buffer)) != -1) {
                fos.write(buffer, 0, leidos);
                bytesCopiados += leidos;

                if (totalBytes > 0) {
                    int porcentajeActual = (int) ((bytesCopiados * 100L) / totalBytes);
                    if (porcentajeActual >= ultimoPorcentajeReportado + 10) {
                        ultimoPorcentajeReportado = (porcentajeActual / 10) * 10;
                        long mbActuales = bytesCopiados / (1024L * 1024L);
                        long mbTotales = totalBytes / (1024L * 1024L);
                        if (listener != null) {
                            listener.onLogReceived(String.format("[CHRONOS_CLONE] -> Progreso boot.wim: %d%% (%d MB / %d MB)",
                                    ultimoPorcentajeReportado, mbActuales, mbTotales));
                        }
                    }
                }
            }
            fos.getFD().sync();
        }
    }

    public int obtenerNumeroDiscoDesdeLetra(String letra) throws Exception {
        if (letra == null || letra.trim().isEmpty()) {
            throw new IllegalArgumentException("La letra de la unidad proporcionada está vacía o es nula.");
        }

        String letraLimpia = letra.replace("\\", "").replace(":", "").trim().toUpperCase().substring(0, 1);

        ProcessBuilder builder = new ProcessBuilder(
                "powershell.exe",
                "-NoProfile",
                "-Command",
                "(Get-Partition -DriveLetter " + letraLimpia + ").DiskNumber"
        );
        builder.redirectErrorStream(true);

        int intentos = 0;
        int maxIntentos = 3;
        String ultimoError = "";

        while (intentos < maxIntentos) {
            Process proceso = builder.start();
            try (Scanner scanner = new Scanner(proceso.getInputStream())) {
                if (scanner.hasNextInt()) {
                    return scanner.nextInt();
                } else {
                    StringBuilder errorPS = new StringBuilder();
                    while (scanner.hasNextLine()) {
                        errorPS.append(scanner.nextLine()).append(" ");
                    }
                    ultimoError = errorPS.toString().trim();
                }
            }

            intentos++;
            if (intentos < maxIntentos) {
                Thread.sleep(1500);
            }
        }

        throw new Exception("No se pudo resolver el disco para la unidad " + letraLimpia + ": después de " + maxIntentos + " intentos. Detalle OS: " + ultimoError);
    }

    private void copiarDirectorioRecursivo(Path origen, Path destino, boolean sobrescribirTodo) throws IOException {
        Files.walkFileTree(origen, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Path directorioDestino = destino.resolve(origen.relativize(dir));
                if (!Files.exists(directorioDestino)) {
                    Files.createDirectories(directorioDestino);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Path archivoDestino = destino.resolve(origen.relativize(file));
                String nombreArchivo = file.getFileName().toString().toLowerCase();

                if (!sobrescribirTodo && (nombreArchivo.startsWith("bcd") || nombreArchivo.equals("boot.sdi")) && Files.exists(archivoDestino)) {
                    return FileVisitResult.CONTINUE;
                }

                Files.copy(file, archivoDestino, StandardCopyOption.REPLACE_EXISTING);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}