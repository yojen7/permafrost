// Reads grey pictures from standard input (int width, int height, then the pixels) and answers each with one line:
// the QR code's text as ZXing 3.5.4 reads it, as it is or turned by a quarter, or "-". Nothing is written to disk.
//   java -Djava.awt.headless=true -cp core-3.5.4.jar QrStream.java
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.io.*;
import java.util.Map;

public class QrStream {
    public static void main(String[] a) throws Exception {
        DataInputStream in = new DataInputStream(new BufferedInputStream(System.in, 1 << 22));
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, "UTF-8");
        while (true) {
            int w, h;
            try { w = in.readInt(); h = in.readInt(); } catch (EOFException e) { return; }
            byte[] px = new byte[w * h];
            in.readFully(px);
            String text = read(px, w, h);
            if (text == null) text = read(turned(px, w, h), h, w);
            out.println(text == null ? "-" : text.replace('\n', ' '));
        }
    }

    static String read(byte[] px, int w, int h) {
        try {
            BinaryBitmap b = new BinaryBitmap(new HybridBinarizer(new PlanarYUVLuminanceSource(px, w, h, 0, 0, w, h, false)));
            return new QRCodeReader().decode(b, Map.of(DecodeHintType.TRY_HARDER, true)).getText();
        } catch (ReaderException e) { return null; }
    }

    static byte[] turned(byte[] px, int w, int h) {
        byte[] t = new byte[px.length];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) t[x * h + h - 1 - y] = px[y * w + x];
        return t;
    }
}
