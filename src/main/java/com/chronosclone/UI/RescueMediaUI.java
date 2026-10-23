package com.chronosclone.UI;

import com.chronosclone.service.BackupListener;
import com.chronosclone.service.RescueMediaService;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.nio.charset.StandardCharsets;

/**
 * Interfaz Gráfica para la creación de Medios de Rescate (WinPE).
 * Advierte sobre el formateo y muestra el progreso de inyección de disco.
 */
public class RescueMediaUI extends JDialog implements BackupListener {

    private JTextField txtUnidadUSB;
    private JButton btnPreparar;
    private JTextArea txtConsolaLogs;
    private JProgressBar barraProgreso;
    private JLabel lblEstado;
    private JButton btnCancelar;

    public RescueMediaUI(JFrame parent) {
        // Configuramos el JDialog como MODAL (bloquea la ventana de atrás)
        super(parent, "Creador de Booteables", true);
        // Aumentamos el ancho a 780 para evitar recortes de FlowLayout en pantallas con escalado DPI
        setSize(780, 500);
        setLocationRelativeTo(parent);
        setLayout(new BorderLayout(15, 15));

        Font fuenteBase = new Font("Segoe UI", Font.PLAIN, 14);
        Font fuenteBotones = new Font("Segoe UI", Font.BOLD, 14);

        // =========================================================
        // PANEL SUPERIOR (Advertencia y Controles)
        // =========================================================
        JPanel panelTop = new JPanel(new BorderLayout(10, 10));
        panelTop.setBorder(new EmptyBorder(15, 20, 0, 20));

        JLabel lblAdvertencia = new JLabel("<html><b>⚠️ ATENCIÓN:</b> Este proceso <b>BORRARÁ TODOS LOS DATOS</b> de la unidad seleccionada.<br>Asegúrese de respaldar sus archivos antes de continuar.</html>");
        lblAdvertencia.setForeground(new Color(246, 193, 0, 255)); // Rojo de alerta
        lblAdvertencia.setFont(fuenteBase);
        panelTop.add(lblAdvertencia, BorderLayout.NORTH);

        JPanel panelControles = new JPanel(new FlowLayout(FlowLayout.LEFT, 15, 10));
        JLabel lblUnidad = new JLabel("Letra de USB (Ej. E:\\):");
        lblUnidad.setFont(fuenteBase);

        txtUnidadUSB = new JTextField(7);
        txtUnidadUSB.setFont(fuenteBase);

        // Botón rojo indicando acción destructiva
        btnPreparar = new JButton("Crear USB Booteable");
        btnPreparar.setFont(fuenteBotones);
        btnPreparar.setBackground(new Color(220, 53, 69)); // Rojo comercial
        btnPreparar.setForeground(Color.WHITE);
        btnPreparar.setFocusPainted(false);

        panelControles.add(lblUnidad);
        panelControles.add(txtUnidadUSB);
        panelControles.add(btnPreparar);

        panelTop.add(panelControles, BorderLayout.CENTER);
        add(panelTop, BorderLayout.NORTH);

        // =========================================================
        // PANEL CENTRAL (Consola Limpia)
        // =========================================================
        txtConsolaLogs = new JTextArea();
        txtConsolaLogs.setEditable(false);
        txtConsolaLogs.setBackground(new Color(30, 30, 30));
        txtConsolaLogs.setForeground(new Color(0, 255, 0)); // Texto verde corporativo
        txtConsolaLogs.setFont(new Font("Consolas", Font.PLAIN, 13));
        txtConsolaLogs.setBorder(new EmptyBorder(10, 10, 10, 10));

        JScrollPane scrollConsola = new JScrollPane(txtConsolaLogs);
        scrollConsola.setBorder(new EmptyBorder(0, 20, 0, 20));
        add(scrollConsola, BorderLayout.CENTER);

        // =========================================================
        // PANEL INFERIOR (Estado y Progreso)
        // =========================================================
        JPanel panelInferior = new JPanel(new BorderLayout());

        JPanel panelEstado = new JPanel(new BorderLayout(10, 10));
        panelEstado.setBorder(new EmptyBorder(10, 20, 10, 20));

        lblEstado = new JLabel("Estado: Esperando unidad USB...");
        lblEstado.setFont(fuenteBase);

        barraProgreso = new JProgressBar();
        barraProgreso.setIndeterminate(false);

        panelEstado.add(lblEstado, BorderLayout.WEST);
        panelEstado.add(barraProgreso, BorderLayout.CENTER);

        // --- Botón de Salida ---
        JPanel panelBoton = new JPanel(new FlowLayout(FlowLayout.RIGHT, 20, 10));
        btnCancelar = new JButton("Cancelar y Volver");
        btnCancelar.setFont(fuenteBase);
        btnCancelar.addActionListener(e -> dispose());
        panelBoton.add(btnCancelar);

        panelInferior.add(panelEstado, BorderLayout.NORTH);
        panelInferior.add(panelBoton, BorderLayout.SOUTH);

        add(panelInferior, BorderLayout.SOUTH);

        // =========================================================
        // EVENTOS
        // =========================================================
        btnPreparar.addActionListener(e -> validarYEjecutar());
    }

    private void validarYEjecutar() {
        String unidad = txtUnidadUSB.getText().trim().toUpperCase();

        if (unidad.isEmpty() || !unidad.matches("^[A-Z]:\\\\?$")) {
            JOptionPane.showMessageDialog(this,
                    "Ingrese una letra de unidad válida.\nEjemplo: E:\\ o E:",
                    "Validación Fallida",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }

        // 🛡️ DOBLE VALIDACIÓN DE SEGURIDAD
        int confirmacion = JOptionPane.showConfirmDialog(this,
                "¿Desea FORMATEAR la unidad " + unidad + "?\nTodos los datos se perderán irreversiblemente.",
                "Advertencia",
                JOptionPane.YES_NO_OPTION,
                JOptionPane.WARNING_MESSAGE);

        if (confirmacion != JOptionPane.YES_OPTION) {
            onLogReceived("[CHRONOS_CLONE] Operación cancelada. USB sin cambios.");
            return;
        }

        // Bloqueamos la interfaz
        btnPreparar.setEnabled(false);
        txtUnidadUSB.setEnabled(false);
        btnCancelar.setEnabled(false); // Evitar cierre accidental durante el formateo
        barraProgreso.setIndeterminate(true);
        lblEstado.setText("Estado: Ejecutando modificando formato de USB...");

        txtConsolaLogs.setText("==================================================\n");
        txtConsolaLogs.append("     Iniciando Booteable - Unidad: " + unidad + "\n");
        txtConsolaLogs.append("==================================================\n");

        // Ejecución en hilo secundario
        Thread worker = new Thread(() -> {
            try {
                RescueMediaService motorUSB = new RescueMediaService();

                // PASO 1: Validación Arquitectónica (Verificar si ya fabricaron el WinPE)
                java.io.File plantilla = new java.io.File(System.getProperty("user.dir") + java.io.File.separator + "Entorno_ChronosClone");
                if (!plantilla.exists()) {
                    throw new Exception("ACCIÓN NECESARIA. Regrese y ejecute 'Fabricar Entorno (boot.wim)' para contar con el entorno de inicio del booteable.");
                }

                // PASO 2: Traducir la letra (Ej: "E:\") a su número de disco físico
                onLogReceived("[CHRONOS_CLONE] Verificando unidad de almacenamiento booteable...");
                int discoFisico = motorUSB.obtenerNumeroDiscoDesdeLetra(unidad);

                // PASO 3: Ejecutar el formateo, copia de boot.wim y reorientación BCD Ramdisk
                boolean usbLista = motorUSB.prepararUSBFisica(discoFisico, unidad, RescueMediaUI.this);

                if (!usbLista) {
                    throw new Exception("La preparación y configuración de arranque en la unidad " + unidad + " ha fallado.");
                }

                // PASO 4: Si se formateó correctamente, inyectar la carpeta WinPE
                if (usbLista) {
                    // Nos aseguramos de mandar la ruta con la barra final (Ej: E:\)
                    String rutaFinal = unidad.endsWith("\\") ? unidad : unidad + "\\";
                    boolean copiaExitosa = motorUSB.crearCarpetaRescate(rutaFinal, RescueMediaUI.this);

                    if (!copiaExitosa) {
                        throw new Exception("Falló la copia de los archivos del sistema hacia la memoria USB.");
                    }
                } else {
                    throw new Exception("La asignación de formato a la unidad " + unidad + " ha fallado.");
                }

                // PASO 5: Finalización Exitosa (Mutación de la Interfaz)
                SwingUtilities.invokeLater(() -> {
                    barraProgreso.setIndeterminate(false);
                    barraProgreso.setValue(100);
                    lblEstado.setText("Estado: ¡USB Bootable creada con éxito!");

                    // Restaurar botón de cierre
                    btnCancelar.setText("Cerrar");
                    btnCancelar.setEnabled(true);
                });

            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    barraProgreso.setIndeterminate(false);
                    lblEstado.setText("Estado: Error al preparar la USB.");
                    onErrorReceived(ex.getMessage());
                    btnCancelar.setText("Cerrar");
                    btnCancelar.setEnabled(true);
                });
            }
        });
        worker.start();
    }

    // =========================================================================
    // CUMPLIMIENTO DEL CONTRATO BACKUPLISTENER
    // =========================================================================

    @Override
    public void onLogReceived(String linea) {
        SwingUtilities.invokeLater(() -> {
            txtConsolaLogs.append(linea + "\n");
            txtConsolaLogs.setCaretPosition(txtConsolaLogs.getDocument().getLength());
        });
    }

    @Override
    public void onErrorReceived(String error) {
        SwingUtilities.invokeLater(() -> {
            txtConsolaLogs.append("[ERROR CRÍTICO] " + error + "\n");
            txtConsolaLogs.setCaretPosition(txtConsolaLogs.getDocument().getLength());
        });
    }

    @Override
    public void onBackupComplete() {
        // Módulo de restauración: No requiere lógica visual tras el cierre de wbengine
    }
}