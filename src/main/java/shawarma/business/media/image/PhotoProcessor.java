package shawarma.business.media.image;

import com.drew.imaging.jpeg.JpegMetadataReader;
import com.drew.imaging.jpeg.JpegProcessingException;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.ExifReader;
import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Semaphore;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.springframework.stereotype.Component;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;

@Component
public class PhotoProcessor {

    private static final int MAX_INPUT_BYTES = 8 * 1024 * 1024;
    private static final int MAX_INPUT_PIXELS = 24_000_000;
    private static final int MAX_INPUT_SIDE = 12_000;
    private static final int MAX_OUTPUT_SIDE = 1_600;
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
    private static final byte[] JPEG_SIGNATURE = {(byte) 0xff, (byte) 0xd8, (byte) 0xff};

    private final Semaphore processingSlots = new Semaphore(2);

    public NormalizedPhoto process(InputStream input) {
        processingSlots.acquireUninterruptibly();
        try {
            byte[] bytes = input.readNBytes(MAX_INPUT_BYTES + 1);
            if (bytes.length == 0) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "Файл фотографии пуст");
            }
            if (bytes.length > MAX_INPUT_BYTES) {
                throw new ApiException(ErrorCode.PHOTO_TOO_LARGE, "Размер файла превышает 8 МБ");
            }
            BufferedImage image = decodeAndResize(bytes, format(bytes));
            return new NormalizedPhoto(encodeJpeg(image), "image/jpeg", image.getWidth(), image.getHeight());
        } catch (IOException exception) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Не удалось обработать фотографию", exception);
        } finally {
            processingSlots.release();
        }
    }

    private static String format(byte[] bytes) {
        if (startsWith(bytes, JPEG_SIGNATURE)) {
            return "jpeg";
        }
        if (startsWith(bytes, PNG_SIGNATURE)) {
            return "png";
        }
        throw new ApiException(ErrorCode.PHOTO_UNSUPPORTED_FORMAT, "Поддерживаются фотографии JPEG и PNG");
    }

    private static boolean startsWith(byte[] bytes, byte[] signature) {
        return bytes.length >= signature.length
                && Arrays.equals(bytes, 0, signature.length, signature, 0, signature.length);
    }

    private static BufferedImage decodeAndResize(byte[] bytes, String format) throws IOException {
        var reader = ImageIO.getImageReadersByFormatName(format).next();
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            reader.setInput(stream, true, true);
            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            int longestSide = Math.max(width, height);
            if (longestSide > MAX_INPUT_SIDE || (long) width * height > MAX_INPUT_PIXELS) {
                throw new ApiException(
                        ErrorCode.PHOTO_TOO_LARGE, "Размеры фотографии превышают 12 000 пикселей или 24 Мп");
            }
            if (width <= 0 || height <= 0) {
                throw new IOException("Invalid image dimensions");
            }
            int subsampling = Math.max(1, longestSide / MAX_OUTPUT_SIDE);
            var readParams = reader.getDefaultReadParam();
            readParams.setSourceSubsampling(subsampling, subsampling, 0, 0);
            BufferedImage source = reader.read(0, readParams);
            int orientation = "jpeg".equals(format) ? readOrientation(bytes) : 1;
            boolean swapsDimensions = orientation >= 5;
            double scale = Math.min(1, (double) MAX_OUTPUT_SIDE / longestSide);
            return resize(
                    source,
                    orientation,
                    scaledSide(swapsDimensions ? height : width, scale),
                    scaledSide(swapsDimensions ? width : height, scale));
        } finally {
            reader.dispose();
        }
    }

    private static int scaledSide(int pixels, double scale) {
        return Math.max(1, (int) Math.round(pixels * scale));
    }

    private static int readOrientation(byte[] jpeg) {
        try {
            var metadata = JpegMetadataReader.readMetadata(new ByteArrayInputStream(jpeg), List.of(new ExifReader()));
            var exif = metadata.getFirstDirectoryOfType(ExifIFD0Directory.class);
            Integer orientation = exif == null ? null : exif.getInteger(ExifIFD0Directory.TAG_ORIENTATION);
            return orientation != null && orientation >= 1 && orientation <= 8 ? orientation : 1;
        } catch (JpegProcessingException | IOException exception) {
            // Повреждённый EXIF не мешает сохранить уже декодированное фото.
            return 1;
        }
    }

    private static BufferedImage resize(BufferedImage source, int orientation, int width, int height) {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            int sourceWidth = source.getWidth();
            int sourceHeight = source.getHeight();
            boolean swapsDimensions = orientation >= 5;
            var transform = AffineTransform.getScaleInstance(
                    (double) width / (swapsDimensions ? sourceHeight : sourceWidth),
                    (double) height / (swapsDimensions ? sourceWidth : sourceHeight));
            transform.concatenate(orientationTransform(orientation, sourceWidth, sourceHeight));
            graphics.drawImage(source, transform, null);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private static AffineTransform orientationTransform(int orientation, int width, int height) {
        return switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, width, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, width, height);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, height);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, height, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, height, width);
            case 8 -> new AffineTransform(0, -1, 1, 0, 0, width);
            default -> new AffineTransform();
        };
    }

    private static byte[] encodeJpeg(BufferedImage image) throws IOException {
        var output = new ByteArrayOutputStream();
        var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (var stream = new MemoryCacheImageOutputStream(output)) {
            writer.setOutput(stream);
            var writeParams = writer.getDefaultWriteParam();
            writeParams.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            writeParams.setCompressionQuality(0.85f);
            writer.write(null, new IIOImage(image, null, null), writeParams);
        } finally {
            writer.dispose();
        }
        return output.toByteArray();
    }

    public record NormalizedPhoto(byte[] bytes, String contentType, int width, int height) {

        public NormalizedPhoto {
            bytes = bytes.clone();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }
    }
}
