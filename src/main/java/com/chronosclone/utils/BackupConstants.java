package com.chronosclone.utils;

public class BackupConstants {

    // =====================================================================
    // POLÍTICAS CORPORATIVAS DE RETENCIÓN Y REINTENTOS
    // =====================================================================
    public static final int MAX_INTENTOS_ERROR = 3;
    public static final int MAX_COPIAS_RETENCION = 5; // Días de historial a conservar en Servidor/USB

    // =====================================================================
    // CREDENCIALES DE INFRAESTRUCTURA (Túnel Seguro SMB)
    // NOTA: Para producción real, se recomienda encriptar estas cadenas
    // =====================================================================
    public static final String SMB_USER = "SILANES\\UsuarioServicioBackup";
    public static final String SMB_PASS = "TuPasswordSeguro123";

    // =====================================================================
    // MENSAJES DE ESTADO DE WINDOWS (Bilingüe / Multi-idioma)
    // =====================================================================
    // Cadenas de Éxito
    public static final String MSG_SUCCESS_ES = "completó correctamente";
    public static final String MSG_SUCCESS_EN = "successfully completed";
    public static final String MSG_SUCCESS_UPPER = "EXITOSAMENTE";

    // Cadenas de Errores Críticos (Para abortar el backup)
    public static final String ERR_EXIT_CODE = "código de salida";
    public static final String ERR_FAILED = "failed";
    public static final String ERR_ERROR = "error";
    public static final String ERR_NOT_SUPPORTED = "no admite";
    public static final String ERR_COULD_NOT = "no se pudo";
    public static final String ERR_INSUFFICIENT_SPACE = "espacio disponible insuficiente"; // Nuevo bloqueador de retención fallida

    // =====================================================================
    // COMANDOS DEL MOTOR DE RESPALDO (wbadmin)
    // =====================================================================
    // Comando base. Incluye -allCritical para garantizar recuperación Bare Metal.
    // %s será reemplazado por la unidad destino (ej. D:\ o \\Servidor\Ruta)
    public static final String CMD_BACKUP_TEMPLATE = "wbadmin start backup -backupTarget:\"%s\" -include:C: -allCritical -quiet";

    // Comando de Poda de Retención Local VSS.
    // %1$d = Número de versiones | %2$s = Unidad Destino
    public static final String CMD_PRUNE_VSS = "wbadmin delete backup -keepVersions:%d -backupTarget:\"%s\" -quiet";

    // =====================================================================
    // COMANDOS DEL MOTOR DE RESTAURACIÓN BARE METAL (WinPE)
    // =====================================================================
    // Comando para listar el catálogo de respaldos disponibles en un disco
    public static final String CMD_RESTORE_GET_VERSIONS = "wbadmin get versions -backupTarget:%s";

    // Comando destructivo para recrear particiones y volcar la imagen
    // %1$s = VersionID | %2$s = LetraDisco | %3$s = MachineName
    public static final String CMD_RESTORE_SYSRECOVERY = "wbadmin start sysrecovery -version:%s -backupTarget:%s -machine:%s -restoreAllVolumes -recreateDisks -quiet";
}