package com.artisha.connect;

import javax.imageio.ImageIO;
import javax.swing.JFileChooser;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDragEvent;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.dnd.DropTargetEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.function.Consumer;

/** Accepts backdrop images from files, the clipboard and drag-and-drop, then stores a safe PNG copy. */
final class BackdropImageSupport {
    private static final int MAX_EDGE = 4096;

    private BackdropImageSupport() {}

    static final class Selection {
        final BufferedImage image;
        final String name;
        Selection(BufferedImage image, String name) {
            this.image = image;
            this.name = name == null || name.isBlank() ? "Изображение" : name;
        }
    }

    static Selection fromFile(File file) throws Exception {
        if (file == null || !file.isFile()) throw new IllegalArgumentException("Файл изображения не найден");
        BufferedImage image = ImageIO.read(file);
        if (image == null) throw new IllegalArgumentException("Формат не поддерживается. Используйте PNG, JPG, GIF, BMP или TIFF");
        return new Selection(image, file.getName());
    }

    static Selection fromClipboard() {
        try {
            return fromTransferable(Toolkit.getDefaultToolkit().getSystemClipboard().getContents(null));
        } catch (Exception ignored) { return null; }
    }

    static Selection fromTransferable(Transferable transferable) {
        if (transferable == null) return null;
        try {
            if (transferable.isDataFlavorSupported(DataFlavor.imageFlavor)) {
                Object data = transferable.getTransferData(DataFlavor.imageFlavor);
                if (data instanceof Image) {
                    BufferedImage image = toBufferedImage((Image) data);
                    if (image != null) return new Selection(image, "Из буфера обмена");
                }
            }
            if (transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                Object data = transferable.getTransferData(DataFlavor.javaFileListFlavor);
                if (data instanceof List<?>) {
                    for (Object item : (List<?>) data) {
                        if (!(item instanceof File)) continue;
                        try { return fromFile((File) item); } catch (Exception ignored) {}
                    }
                }
            }
            if (transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                Object data = transferable.getTransferData(DataFlavor.stringFlavor);
                if (data instanceof String) {
                    File file = new File(((String) data).trim());
                    if (file.isFile()) { try { return fromFile(file); } catch (Exception ignored) {} }
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    static Selection chooseFile(Component parent) throws Exception {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Выбор изображения для фона");
        chooser.setAcceptAllFileFilterUsed(false);
        chooser.setFileFilter(new FileNameExtensionFilter("Изображения (PNG, JPG, GIF, BMP, TIFF)", ImageIO.getReaderFileSuffixes()));
        if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) return null;
        return fromFile(chooser.getSelectedFile());
    }

    /** Installs DnD for Explorer/browser drops: image data or image files are both accepted. */
    static void installDropTarget(Component component, Consumer<Selection> onDrop) {
        installDropTarget(component, onDrop, null);
    }

    static void installDropTarget(Component component, Consumer<Selection> onDrop, Consumer<Boolean> onDragState) {
        DropTargetAdapter listener = new DropTargetAdapter() {
            @Override public void dragEnter(DropTargetDragEvent event) {
                boolean ok = supports(event.getCurrentDataFlavors());
                if (ok) event.acceptDrag(DnDConstants.ACTION_COPY); else event.rejectDrag();
                if (onDragState != null) onDragState.accept(ok);
            }
            @Override public void dragOver(DropTargetDragEvent event) {
                if (supports(event.getCurrentDataFlavors())) event.acceptDrag(DnDConstants.ACTION_COPY); else event.rejectDrag();
            }
            @Override public void dropActionChanged(DropTargetDragEvent event) {
                if (supports(event.getCurrentDataFlavors())) event.acceptDrag(DnDConstants.ACTION_COPY);
            }
            @Override public void dragExit(DropTargetEvent event) {
                if (onDragState != null) onDragState.accept(false);
            }
            @Override public void drop(DropTargetDropEvent event) {
                if (onDragState != null) onDragState.accept(false);
                try {
                    if (!supports(event.getCurrentDataFlavors())) { event.rejectDrop(); return; }
                    event.acceptDrop(DnDConstants.ACTION_COPY);
                    Selection selection = fromTransferable(event.getTransferable());
                    event.dropComplete(selection != null);
                    if (selection != null) onDrop.accept(selection);
                } catch (Exception e) { event.dropComplete(false); }
            }
        };
        new DropTarget(component, DnDConstants.ACTION_COPY, listener, true);
    }

    private static boolean supports(DataFlavor[] flavors) {
        if (flavors == null) return false;
        for (DataFlavor flavor : flavors) {
            if (DataFlavor.imageFlavor.equals(flavor) || DataFlavor.javaFileListFlavor.equals(flavor)) return true;
        }
        return false;
    }

    /** Writes a bounded-size PNG into the app data directory and returns its absolute path. */
    static String store(Store store, Selection selection) throws Exception {
        if (store == null || selection == null || selection.image == null) throw new IllegalArgumentException("Изображение не выбрано");
        Path dir = store.dataDir.resolve("backgrounds");
        Files.createDirectories(dir);
        Path target = dir.resolve("custom-background.png");
        Path temp = dir.resolve("custom-background.tmp");
        BufferedImage normalized = normalize(selection.image);
        if (!ImageIO.write(normalized, "png", temp.toFile())) throw new IllegalStateException("Не удалось сохранить изображение");
        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        return target.toAbsolutePath().toString();
    }

    private static BufferedImage toBufferedImage(Image image) {
        if (image instanceof BufferedImage) return (BufferedImage) image;
        int w = Math.max(1, image.getWidth(null)), h = Math.max(1, image.getHeight(null));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        try { g.drawImage(image, 0, 0, null); } finally { g.dispose(); }
        return out;
    }

    private static BufferedImage normalize(BufferedImage source) {
        int w = Math.max(1, source.getWidth()), h = Math.max(1, source.getHeight());
        double scale = Math.min(1.0, MAX_EDGE / (double) Math.max(w, h));
        int nw = Math.max(1, (int) Math.round(w * scale)), nh = Math.max(1, (int) Math.round(h * scale));
        BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(source, 0, 0, nw, nh, null);
        } finally { g.dispose(); }
        return out;
    }
}
