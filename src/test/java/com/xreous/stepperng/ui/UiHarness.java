package com.xreous.stepperng.ui;

import burp.api.montoya.MontoyaApi;
import com.xreous.stepperng.Stepper;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.plaf.FontUIResource;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Headless layout and paint harness for Stepper's Swing panels.
 *
 * <p>Burp isn't needed: {@link #installMontoyaStub()} stands in for the Montoya API, with plain
 * text areas in place of Burp's HTTP editors. Panels are laid out by hand (headless components
 * have no peer, so nothing lays them out for you) and painted to PNG for inspection.
 *
 * <p>Requires {@code -Djava.awt.headless=true} and
 * {@code --add-opens java.desktop/javax.swing=ALL-UNNAMED} (see build.gradle).
 */
public final class UiHarness {

    /** Screenshots land here; the directory is created on demand. */
    public static final File OUT_DIR = new File(System.getProperty("stepper.uiHarnessDir", "build/ui-harness"));

    private UiHarness() {}

    public static void installMontoyaStub() {
        Stepper.montoya = (MontoyaApi) stub(MontoyaApi.class);
    }

    public static void removeMontoyaStub() {
        Stepper.montoya = null;
    }

    private static Object stub(Class<?> iface) {
        return Proxy.newProxyInstance(UiHarness.class.getClassLoader(), new Class<?>[]{iface}, (p, m, a) -> {
            Class<?> rt = m.getReturnType();
            switch (m.getName()) {
                case "uiComponent": return new JScrollPane(new JTextArea("GET /login HTTP/1.1\nHost: example.com\n\n"));
                case "toString": return "MontoyaStub(" + iface.getSimpleName() + ")";
                case "hashCode": return System.identityHashCode(p);
                case "equals": return p == a[0];
                default: break;
            }
            if (rt == boolean.class) return false;
            if (rt == int.class || rt == long.class) return 0;
            if (rt == Optional.class) return Optional.empty();
            if (rt.isInterface()) return stub(rt);
            return null;
        });
    }

    /** Scales every UIManager font, as a HiDPI or large-font Burp setup would. Returns an undo handle. */
    public static Runnable scaleFonts(float factor) {
        Map<Object, Object> saved = new HashMap<>();
        for (Object key : UIManager.getLookAndFeelDefaults().keySet().toArray()) {
            Object v = UIManager.get(key);
            if (v instanceof FontUIResource f) {
                saved.put(key, v);
                UIManager.put(key, new FontUIResource(f.deriveFont(f.getSize2D() * factor)));
            }
        }
        return () -> saved.forEach(UIManager::put);
    }

    public static void layoutAll(Component c) {
        if (c instanceof Container ct) {
            ct.doLayout();
            for (Component ch : ct.getComponents()) layoutAll(ch);
        }
    }

    /** Headless JTables never get addNotify, so their headers aren't installed; do it by hand. */
    public static void installTableHeaders(Component root) {
        for (JTable t : tables(root)) {
            try {
                var m = JTable.class.getDeclaredMethod("configureEnclosingScrollPane");
                m.setAccessible(true);
                m.invoke(t);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("run with --add-opens java.desktop/javax.swing=ALL-UNNAMED", e);
            }
        }
    }

    /** Lays out repeatedly, draining the EDT between passes so invokeLater work and resize events run. */
    public static void settle(Component root) throws Exception {
        SwingUtilities.invokeAndWait(() -> installTableHeaders(root));
        for (int i = 0; i < 6; i++) {
            SwingUtilities.invokeAndWait(() -> layoutAll(root));
            SwingUtilities.invokeAndWait(() -> {});
            Thread.sleep(20);
        }
    }

    public static void onEdt(ThrowingRunnable r) throws Exception {
        Exception[] err = new Exception[1];
        SwingUtilities.invokeAndWait(() -> {
            try { r.run(); } catch (Exception e) { err[0] = e; }
        });
        if (err[0] != null) throw err[0];
    }

    public interface ThrowingRunnable { void run() throws Exception; }

    public static File snap(Component c, String name) throws Exception {
        OUT_DIR.mkdirs();
        File f = new File(OUT_DIR, name + ".png");
        onEdt(() -> {
            BufferedImage img = new BufferedImage(Math.max(1, c.getWidth()), Math.max(1, c.getHeight()), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            c.printAll(g);
            g.dispose();
            ImageIO.write(img, "png", f);
        });
        return f;
    }

    public static List<JTable> tables(Component root) {
        List<JTable> out = new ArrayList<>();
        if (root instanceof JTable t) out.add(t);
        else if (root instanceof Container ct) for (Component ch : ct.getComponents()) out.addAll(tables(ch));
        return out;
    }

    @SuppressWarnings("unchecked")
    public static <T> T field(Object o, String name) throws ReflectiveOperationException {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return (T) f.get(o);
    }
}
