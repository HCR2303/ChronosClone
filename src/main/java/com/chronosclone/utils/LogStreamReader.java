package com.chronosclone.utils;

import com.chronosclone.service.BackupListener;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;

public class LogStreamReader extends Thread {

    private final InputStream inputStream;
    private final BackupListener listener;
    private final boolean isErrorStream;

    public LogStreamReader(InputStream inputStream, boolean isErrorStream, BackupListener listener) {
        this.inputStream = inputStream;
        this.isErrorStream = isErrorStream;
        this.listener = listener;
    }

    @Override
    public void run() {
        // Excelente decisión arquitectónica usar CP850 para capturar acentos nativos del CMD
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream, Charset.forName("CP850")))) {

            String linea;
            while ((linea = reader.readLine()) != null) {

                // ESCUDO DE RENDIMIENTO: Limpiamos la basura de consola en el origen
                String lineaLimpia = linea.trim();

                // Si la línea está vacía, no molestamos al Cerebro (BackupService). La ignoramos.
                if (lineaLimpia.isEmpty()) {
                    continue;
                }

                // Entregamos datos 100% limpios al Orquestador
                if (isErrorStream) {
                    listener.onErrorReceived(lineaLimpia);
                } else {
                    listener.onLogReceived(lineaLimpia);
                }
            }
        } catch (IOException e) {
            listener.onErrorReceived("Error fatal leyendo flujo de Windows: " + e.getMessage());
        }
    }
}