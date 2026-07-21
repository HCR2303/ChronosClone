package com.chronosclone.service;

/**
 * Contrato del Patrón Observer para ChronosClone.
 * Define los canales de comunicación asíncronos entre los motores de bajo nivel del SO
 * (BackupService, RestoreService, RescueMediaService) y las interfaces visuales de usuario.
 */
public interface BackupListener {

    /**
     * Canal para transmitir en vivo las trazas informativas de ejecución del sistema.
     * @param linea Texto plano escupido por el buffer de CMD.
     */
    void onLogReceived(String linea);

    /**
     * Canal de emergencia para reportar fallas críticas de permisos o del sistema operativo.
     * @param error Descripción del fallo interceptado.
     */
    void onErrorReceived(String error);

    /**
     * Evento de ciclo de vida que gatilla la liberación de recursos en el Front-End.
     * Es invocado obligatoriamente por el motor backend al finalizar con éxito o abortar una tarea.
     */
    void onBackupComplete();
}