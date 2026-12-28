import com.artisha.vpn.rust.RustCore;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;

/** Linux/X11 smoke test: creates a titled window and verifies KWin blur property can be toggled. */
public final class X11BlurSmoke {
    private X11BlurSmoke() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 1) throw new IllegalArgumentException("usage: X11BlurSmoke <libartisha_core.so>");
        System.load(args[0]);
        final String title = "Artisha X11 Blur Smoke";
        final JFrame[] window = new JFrame[1];
        SwingUtilities.invokeAndWait(() -> {
            JFrame frame = new JFrame(title);
            frame.setUndecorated(true);
            frame.setSize(320, 180);
            frame.setLocation(120, 120);
            frame.setVisible(true);
            window[0] = frame;
        });
        Thread.sleep(1000);
        boolean on = RustCore.nativeSetBackdropBlur(title, true);
        System.out.println("X11_BLUR_ON=" + on);
        boolean off = RustCore.nativeSetBackdropBlur(title, false);
        System.out.println("X11_BLUR_OFF=" + off);
        SwingUtilities.invokeAndWait(() -> window[0].dispose());
        if (!on) System.exit(2);
        if (!off) System.exit(3);
        System.out.println("X11_BLUR_SMOKE_OK");
        System.exit(0);
    }
}
