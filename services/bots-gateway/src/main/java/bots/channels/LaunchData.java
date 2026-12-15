package bots.channels;

import bots.web.Failure;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public record LaunchData(JsonNode user, long timestamp) {
    public static LaunchData verify(String raw, String token, ObjectMapper json) {
        if (raw == null || raw.isEmpty() || raw.length() > 16384) throw Failure.invalid();
        try {
            var fields = new TreeMap<String, String>();
            for (String part : raw.split("&", -1)) {
                int delimiter = part.indexOf('=');
                if (delimiter <= 0) throw Failure.unauthorized();
                String key = URLDecoder.decode(part.substring(0, delimiter), StandardCharsets.UTF_8);
                String value = URLDecoder.decode(part.substring(delimiter + 1), StandardCharsets.UTF_8);
                if (!key.matches("[a-zA-Z0-9_]+") || value.contains("\n") || fields.put(key, value) != null)
                    throw Failure.unauthorized();
            }
            String hash = fields.remove("hash");
            if (hash == null || hash.length() != 64 || !fields.containsKey("user")) throw Failure.unauthorized();
            String canonical = fields.entrySet().stream()
                    .map(entry -> entry.getKey() + "=" + entry.getValue())
                    .collect(Collectors.joining("\n"));
            byte[] key = hmac("WebAppData".getBytes(StandardCharsets.UTF_8), token);
            if (!MessageDigest.isEqual(hmac(key, canonical), HexFormat.of().parseHex(hash)))
                throw Failure.unauthorized();
            long seconds = Long.parseLong(fields.get("auth_date"));
            long now = Instant.now().getEpochSecond();
            if (seconds < now - 3600 || seconds > now + 60) throw Failure.unauthorized();
            JsonNode user = json.readTree(fields.get("user"));
            if (!user.path("id").isIntegralNumber()
                    || !user.path("id").asString().matches("[1-9][0-9]{0,18}")) throw Failure.unauthorized();
            return new LaunchData(user, seconds * 1000);
        } catch (IllegalArgumentException | JacksonException exception) {
            throw Failure.unauthorized();
        }
    }

    public String name() {
        String first = user.path("first_name").asString("").strip();
        return first.isBlank() || first.length() > 100 || first.indexOf('\0') >= 0 ? "Покупатель" : first;
    }

    private static byte[] hmac(byte[] key, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
