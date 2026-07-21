package com.chronosclone.UI;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.border.TitledBorder;
import java.awt.*;

/**
 * Menú Principal (Dashboard) de chronosclone - Versión Empresarial Simplificada.
 * Presenta una interfaz limpia, centrada y con jerarquía tipográfica para acceder
 * a los 4 módulos principales del sistema sin distractores gráficos.
 */
public class ChronosMainMenu extends JFrame {

    public ChronosMainMenu() {
        // PASO 1: Configuración Maestra de la Ventana
        // Explicación: Compactamos la ventana para adaptarla a la distribución de una sola columna.
        setTitle("ChronosClone - Menú Principal");
        setSize(500, 480);
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setLocationRelativeTo(null);
        setLayout(new BorderLayout());

        // Aplicamos un margen global interno generoso para que el contenido visual respire
        ((JPanel) getContentPane()).setBorder(new EmptyBorder(25, 25, 25, 25));

        // PASO 2: Inicialización del Icono del Sistema (Barra de Títulos / Tareas)
        // Explicación: El logo se mantiene integrado al sistema operativo pero oculto del lienzo de la UI.
        try {
            Image icono = Toolkit.getDefaultToolkit().getImage(getClass().getResource("/img/Icono.png"));
            setIconImage(icono);
        } catch (Exception e) {
            System.out.println("[SISTEMA] Icono de ventana no encontrado.");
        }

        // PASO 3: Panel Central de Opciones (Estructura de Bloques Verticales)
        JPanel panelOpciones = new JPanel();
        panelOpciones.setLayout(new BoxLayout(panelOpciones, BoxLayout.Y_AXIS));

        // Título de bienvenida institucional
        JLabel lblTitulo = new JLabel("Seleccione una operación:");
        lblTitulo.setFont(new Font("Segoe UI", Font.BOLD, 18));
        lblTitulo.setAlignmentX(Component.LEFT_ALIGNMENT);
        panelOpciones.add(lblTitulo);
        panelOpciones.add(Box.createRigidArea(new Dimension(0, 15))); // Espaciador

        // --- Categoría 1: Operaciones Principales ---
        JPanel panelCore = crearPanelCategoria("Gestión de Imágenes");

        JButton btnRespaldo = crearBotonDashboard(
                "Copia de Seguridad (Backup)",
                "Genera una imagen completa del sistema actual."
        );
        JButton btnRestaurar = crearBotonDashboard(
                "Restauración Imagen",
                "Se restaura un SSD desde una imagen ya creada"
        );

        panelCore.add(btnRespaldo);
        panelCore.add(Box.createRigidArea(new Dimension(0, 10)));
        panelCore.add(btnRestaurar);

        panelOpciones.add(panelCore);
        panelOpciones.add(Box.createRigidArea(new Dimension(0, 15))); // Espaciador

        // --- Categoría 2: Herramientas de Despliegue ---
        JPanel panelTools = crearPanelCategoria("Herramientas de Reinicio");

        JButton btnCrearWinPE = crearBotonDashboard(
                "Extracción de Entorno",
                "Se extrae entorno de restauración del sistema actual"
        );
        JButton btnRescueMedia = crearBotonDashboard(
                "Preparar USB Booteable",
                "Formatea una unidad extraíble la convierte en Booteable"
        );

        panelTools.add(btnCrearWinPE);
        panelTools.add(Box.createRigidArea(new Dimension(0, 10)));
        panelTools.add(btnRescueMedia);

        panelOpciones.add(panelTools);

        add(panelOpciones, BorderLayout.CENTER);

        // PASO 4: Enrutamiento de Eventos y Marcos
        // Explicación: Vinculamos limpiamente los disparadores lambda a sus respectivas ventanas o diálogos.
        btnRespaldo.addActionListener(e -> abrirVentanaHija(new ChronosUI(false)));
        btnRestaurar.addActionListener(e -> abrirVentanaHija(new ChronosUI(true)));

        btnCrearWinPE.addActionListener(e -> {
            WinPEFactoryUI factoryUI = new WinPEFactoryUI(this);
            factoryUI.setVisible(true);
        });

        btnRescueMedia.addActionListener(e -> {
            RescueMediaUI rescueUI = new RescueMediaUI(this);
            rescueUI.setVisible(true);
        });
    }

    // =========================================================================
    // MÉTODOS DE APOYO VISUAL EN CORTE EMPRESARIAL
    // =========================================================================

    /**
     * Construye un panel con un borde titulado sutil para agrupar botones.
     */
    private JPanel crearPanelCategoria(String titulo) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);

        TitledBorder borde = BorderFactory.createTitledBorder(
                BorderFactory.createLineBorder(new Color(80, 80, 80)), titulo);
        borde.setTitleFont(new Font("Segoe UI", Font.ITALIC, 12));
        borde.setTitleColor(new Color(150, 150, 150));

        panel.setBorder(BorderFactory.createCompoundBorder(
                borde,
                new EmptyBorder(10, 10, 10, 10)
        ));
        return panel;
    }

    /**
     * Construye un botón estilo "Tile" de Windows usando HTML para la jerarquía de texto.
     */
    private JButton crearBotonDashboard(String titulo, String descripcion) {
        // Estructura HTML para dar formato al botón de manera nativa en Swing
        String html = "<html><table cellpadding='2'><tr>" +
                "<td><b style='font-size:13px; color:#FFFFFF;'>" + titulo + "</b><br>" +
                "<span style='font-size:10px; color:#A0A0A0;'>" + descripcion + "</span></td>" +
                "</tr></table></html>";

        JButton boton = new JButton(html);
        boton.setHorizontalAlignment(SwingConstants.LEFT);
        boton.setFocusPainted(false);
        boton.setCursor(new Cursor(Cursor.HAND_CURSOR));

        // Ajustamos la dimensión máxima horizontal para abarcar el ancho del panel central unificado
        boton.setMaximumSize(new Dimension(450, 60));
        return boton;
    }

    private void abrirVentanaHija(JFrame ventanaDestino) {
        ventanaDestino.setVisible(true);
        this.dispose();
    }
}