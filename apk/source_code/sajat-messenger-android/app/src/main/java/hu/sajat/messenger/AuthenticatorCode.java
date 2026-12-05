package hu.sajat.messenger;

import android.graphics.Bitmap;
import android.graphics.Color;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.util.Map;

final class AuthenticatorCode {
    private AuthenticatorCode() {}

    static boolean isValid(String value) {
        return value.matches("[0-9]{6}");
    }

    static boolean hasTotpClaim(Map<String, Object> claims) {
        return claims.get("firebase") instanceof Map<?, ?> firebase
                && "totp".equals(firebase.get("sign_in_second_factor"));
    }

    static BitMatrix qrMatrix(String uri) throws WriterException {
        return new QRCodeWriter().encode(uri, BarcodeFormat.QR_CODE, 440, 440);
    }

    static Bitmap qrImage(String uri) throws WriterException {
        BitMatrix qr = qrMatrix(uri);
        int size = qr.getWidth();
        int[] pixels = new int[size * size];
        for (int row = 0; row < size; row++) {
            for (int column = 0; column < size; column++) {
                pixels[row * size + column] = qr.get(column, row) ? Color.BLACK : Color.WHITE;
            }
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
    }
}
