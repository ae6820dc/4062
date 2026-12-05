package hu.sajat.messenger;

import android.content.ContentResolver;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

final class MessengerApi {
    static final int MAX_FILE_SIZE = 8 * 1024 * 1024;

    static final class FileTooLarge extends IOException {}

    static void upload(String path, String token, String name, String nonce,
            ContentResolver resolver, Uri file) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream input = resolver.openInputStream(file)) {
            if (input == null) throw new IOException("File unavailable");
            byte[] buffer = new byte[16384];
            for (int count; (count = input.read(buffer)) != -1;) {
                if (bytes.size() + count > MAX_FILE_SIZE) throw new FileTooLarge();
                bytes.write(buffer, 0, count);
            }
        }
        HttpsURLConnection connection = connect("POST", path, token);
        try {
            connection.setRequestProperty("Content-Type", "application/octet-stream");
            connection.setRequestProperty("X-File-Name", URLEncoder.encode(name, "UTF-8").replace("+", "%20"));
            connection.setRequestProperty("X-Message-Nonce", nonce);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(bytes.size());
            try (OutputStream output = connection.getOutputStream()) {
                bytes.writeTo(output);
            }
            if (connection.getResponseCode() == 413) throw new FileTooLarge();
            requireSuccess(connection);
        } finally {
            connection.disconnect();
        }
    }

    static void download(String path, String token, ContentResolver resolver, Uri destination,
            long expectedSize) throws IOException {
        HttpsURLConnection connection = connect("GET", path, token);
        try {
            requireSuccess(connection);
            try (InputStream input = connection.getInputStream();
                    OutputStream output = resolver.openOutputStream(destination, "wt")) {
                if (output == null) throw new IOException("Destination unavailable");
                byte[] buffer = new byte[16384];
                long saved = 0;
                for (int count; (count = input.read(buffer)) != -1;) {
                    saved += count;
                    if (saved > MAX_FILE_SIZE || (expectedSize >= 0 && saved > expectedSize)) {
                        throw new IOException("Unexpected file size");
                    }
                    output.write(buffer, 0, count);
                }
                if (expectedSize >= 0 && saved != expectedSize) throw new IOException("Incomplete file");
            }
        } finally {
            connection.disconnect();
        }
    }

    static JSONObject request(String method, String path, String token, JSONObject body) throws Exception {
        HttpsURLConnection connection = connect(method, path, token);
        try {
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(bytes.length);
                connection.setRequestProperty("Content-Type", "application/json");
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(bytes);
                }
            }
            requireSuccess(connection);
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream response = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                for (int count; (count = input.read(buffer)) != -1;) response.write(buffer, 0, count);
                return new JSONObject(new String(response.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally {
            connection.disconnect();
        }
    }

    private static HttpsURLConnection connect(String method, String path, String token) throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(BuildConfig.BACKEND_URL + path).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setRequestMethod(method);
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(30_000);
        connection.setRequestProperty("Authorization", "Bearer " + token);
        return connection;
    }

    private static void requireSuccess(HttpsURLConnection connection) throws IOException {
        int status = connection.getResponseCode();
        if (status != 200) throw new IOException("HTTP " + status);
    }
}
