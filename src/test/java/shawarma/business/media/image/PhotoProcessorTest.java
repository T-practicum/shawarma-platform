package shawarma.business.media.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;

class PhotoProcessorTest {

    @Test
    void normalizedPhotoKeepsAnIndependentCopyOfBytes() {
        byte[] source = {1, 2};
        var photo = new PhotoProcessor.NormalizedPhoto(source, "image/jpeg", 1, 1);

        source[0] = 3;
        photo.bytes()[1] = 4;

        assertThat(photo.bytes()).containsExactly(new byte[] {1, 2});
    }

    private final PhotoProcessor processor = new PhotoProcessor();

    @Test
    void convertsPngToJpegAndKeepsAspectRatioWhenResizing() throws IOException {
        byte[] input = image("png", 3200, 800);

        var normalized = processor.process(new ByteArrayInputStream(input));
        var decoded = ImageIO.read(new ByteArrayInputStream(normalized.bytes()));

        assertThat(normalized.contentType()).isEqualTo("image/jpeg");
        assertThat(normalized.width()).isEqualTo(1600);
        assertThat(normalized.height()).isEqualTo(400);
        assertThat(decoded.getWidth()).isEqualTo(normalized.width());
        assertThat(decoded.getHeight()).isEqualTo(normalized.height());
    }

    @Test
    void removesExifWhenReencodingJpeg() throws IOException {
        byte[] input = withExifOrientation(image("jpeg", 20, 30), 1);
        var normalized = processor.process(new ByteArrayInputStream(input));

        assertThat(new String(normalized.bytes(), StandardCharsets.ISO_8859_1)).doesNotContain("Exif");
        assertThat(normalized.width()).isEqualTo(20);
        assertThat(normalized.height()).isEqualTo(30);
    }

    @Test
    void rotatesPhoneJpegBeforeRemovingExif() throws IOException {
        var original = new BufferedImage(20, 40, BufferedImage.TYPE_INT_RGB);
        var graphics = original.createGraphics();
        try {
            graphics.setColor(Color.RED);
            graphics.fillRect(0, 0, 20, 20);
            graphics.setColor(Color.BLUE);
            graphics.fillRect(0, 20, 20, 20);
        } finally {
            graphics.dispose();
        }
        byte[] input = withExifOrientation(image("jpeg", original), 6);
        var normalized = processor.process(new ByteArrayInputStream(input));
        var rotated = ImageIO.read(new ByteArrayInputStream(normalized.bytes()));

        assertThat(normalized.width()).isEqualTo(40);
        assertThat(normalized.height()).isEqualTo(20);
        assertThat(new Color(rotated.getRGB(5, 10)).getBlue()).isGreaterThan(200);
        assertThat(new Color(rotated.getRGB(35, 10)).getRed()).isGreaterThan(200);
        assertThat(new String(normalized.bytes(), StandardCharsets.ISO_8859_1)).doesNotContain("Exif");
    }

    @Test
    void rejectsOversizedInput() {
        assertError(new byte[8 * 1024 * 1024 + 1], ErrorCode.PHOTO_TOO_LARGE);
    }

    @Test
    void rejectsOversizedDimensionsBeforeDecodingTheImage() throws IOException {
        byte[] png = image("png", 1, 1);
        var header = ByteBuffer.wrap(png);
        header.putInt(16, 6_000).putInt(20, 5_000);
        var crc = new CRC32();
        crc.update(png, 12, 17);
        header.putInt(29, (int) crc.getValue());

        assertError(png, ErrorCode.PHOTO_TOO_LARGE);
    }

    @Test
    void rejectsUnknownFormatsAndBrokenImages() {
        assertError("<svg/>".getBytes(StandardCharsets.UTF_8), ErrorCode.PHOTO_UNSUPPORTED_FORMAT);
        assertError(new byte[0], ErrorCode.VALIDATION_ERROR);
        assertError(HexFormat.of().parseHex("ffd8ffd9"), ErrorCode.VALIDATION_ERROR);
    }

    private void assertError(byte[] input, ErrorCode code) {
        assertThatThrownBy(() -> processor.process(new ByteArrayInputStream(input)))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo(code));
    }

    private static byte[] image(String format, int width, int height) throws IOException {
        return image(format, new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB));
    }

    private static byte[] image(String format, BufferedImage image) throws IOException {
        var output = new ByteArrayOutputStream();
        ImageIO.write(image, format, output);
        return output.toByteArray();
    }

    private static byte[] withExifOrientation(byte[] jpeg, int orientation) {
        byte[] exif =
                HexFormat.of().parseHex("ffe1002245786966000049492a0008000000010012010300010000000100000000000000");
        exif[28] = (byte) orientation;
        var output = new ByteArrayOutputStream();
        output.write(jpeg, 0, 2);
        output.writeBytes(exif);
        output.write(jpeg, 2, jpeg.length - 2);
        return output.toByteArray();
    }
}
