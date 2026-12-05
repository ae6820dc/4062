package hu.sajat.messenger;

import static org.junit.Assert.*;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.util.Map;
import org.junit.Test;

public class AuthenticatorCodeTest {
    @Test public void acceptsSixDigitsAndKeepsLeadingZero() {
        assertTrue(AuthenticatorCode.isValid("012345"));
        assertFalse(AuthenticatorCode.isValid("12345"));
        assertFalse(AuthenticatorCode.isValid("1234567"));
        assertFalse(AuthenticatorCode.isValid("12-345"));
    }

    @Test public void onlyTotpSessionsUnlockThePreview() {
        assertTrue(AuthenticatorCode.hasTotpClaim(Map.of("firebase", Map.of("sign_in_second_factor", "totp"))));
        assertFalse(AuthenticatorCode.hasTotpClaim(Map.of("firebase", Map.of("sign_in_provider", "password"))));
        assertFalse(AuthenticatorCode.hasTotpClaim(Map.of("firebase", Map.of("sign_in_second_factor", "phone"))));
        assertFalse(AuthenticatorCode.hasTotpClaim(Map.of("sign_in_second_factor", "totp")));
    }

    @Test public void qrPreservesTheAuthenticatorUri() throws Exception {
        String uri = "otpauth://totp/Sajat%20Messenger:test?secret=JBSWY3DPEHPK3PXP&issuer=Sajat%20Messenger";
        BitMatrix qr = AuthenticatorCode.qrMatrix(uri);
        int size = qr.getWidth();
        int[] pixels = new int[size * size];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) pixels[y * size + x] = qr.get(x, y) ? 0xff000000 : 0xffffffff;
        }
        BinaryBitmap image = new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(size, size, pixels)));
        assertEquals(uri, new QRCodeReader().decode(image).getText());
    }
}
