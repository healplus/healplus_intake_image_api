package br.com.healplus.intake.support;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Fotografias sintéticas equivalentes às geradas com Pillow nos testes Python. */
public final class TestImages {

    private TestImages() {
    }

    /** JPEG RGB liso, com perfil ICC sRGB e EXIF opcional. */
    public static byte[] jpeg(int width, int height, boolean icc, byte[] exifTiff) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(new Color(140, 110, 90));
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        byte[] data = encode(image, 0.9f);
        if (exifTiff != null) {
            data = insertSegment(data, 0xE1, concat("Exif\0\0".getBytes(StandardCharsets.ISO_8859_1), exifTiff));
        }
        if (icc) {
            data = withIccProfile(data, ICC_Profile.getInstance(ColorSpace.CS_sRGB).getData());
        }
        return data;
    }

    public static byte[] jpeg() {
        return jpeg(64, 48, true, null);
    }

    /** Insere um segmento APP2 ICC_PROFILE com os bytes informados. */
    public static byte[] withIccProfile(byte[] jpeg, byte[] profile) {
        byte[] header = "ICC_PROFILE\0".getBytes(StandardCharsets.ISO_8859_1);
        return insertSegment(jpeg, 0xE2, concat(header, new byte[] {1, 1}, profile));
    }

    /** Fotografias 640x640 do teste de qualidade: xadrez nítido, borrado ou escuro. */
    public static byte[] qualityJpeg(String kind) {
        BufferedImage image = new BufferedImage(640, 640, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        if ("dark".equals(kind)) {
            graphics.setColor(Color.BLACK);
            graphics.fillRect(0, 0, 640, 640);
        } else {
            for (int x = 0; x < 640; x += 8) {
                for (int y = 0; y < 640; y += 8) {
                    int value = (x + y) % 16 != 0 ? 80 : 180;
                    graphics.setColor(new Color(value, value, value));
                    graphics.fillRect(x, y, 8, 8);
                }
            }
        }
        graphics.dispose();
        if ("blurred".equals(kind)) {
            image = gaussianBlur(image, 12);
        }
        return encode(image, 0.95f);
    }

    public static byte[] png(int width, int height) {
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", output);
            return output.toByteArray();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** Attachment FHIR (contentType, data, size, hash SHA-1) para os bytes dados. */
    public static ObjectNode attachment(byte[] data) {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("contentType", "image/jpeg");
        node.put("data", Base64.getEncoder().encodeToString(data));
        node.put("size", data.length);
        node.put("hash", Base64.getEncoder().encodeToString(sha1(data)));
        return node;
    }

    /**
     * Monta um TIFF EXIF little-endian. Valores Integer viram SHORT, String vira ASCII e
     * Map vira sub-IFD apontado pela tag (por exemplo 34665 ou 34853).
     */
    public static byte[] exif(Map<Integer, Object> ifd0) {
        byte[] header = {'I', 'I', 42, 0, 8, 0, 0, 0};
        return concat(header, ifd(ifd0, 8));
    }

    @SuppressWarnings("unchecked")
    private static byte[] ifd(Map<Integer, Object> entries, int offset) {
        Map<Integer, Object> sorted = new TreeMap<>(entries);
        int count = sorted.size();
        int dataStart = offset + 2 + 12 * count + 4;
        ByteArrayOutputStream extra = new ByteArrayOutputStream();
        ByteBuffer directory = ByteBuffer.allocate(2 + 12 * count + 4).order(ByteOrder.LITTLE_ENDIAN);
        directory.putShort((short) count);
        for (Map.Entry<Integer, Object> entry : sorted.entrySet()) {
            directory.putShort(entry.getKey().shortValue());
            Object value = entry.getValue();
            if (value instanceof Integer number) {
                directory.putShort((short) 3).putInt(1).putShort(number.shortValue()).putShort((short) 0);
            } else if (value instanceof String text) {
                byte[] bytes = (text + "\0").getBytes(StandardCharsets.UTF_8);
                directory.putShort((short) 2).putInt(bytes.length);
                if (bytes.length <= 4) {
                    directory.put(java.util.Arrays.copyOf(bytes, 4));
                } else {
                    directory.putInt(dataStart + extra.size());
                    extra.writeBytes(bytes);
                    if (extra.size() % 2 == 1) {
                        extra.write(0);
                    }
                }
            } else if (value instanceof Map<?, ?> nested) {
                int nestedOffset = dataStart + extra.size();
                directory.putShort((short) 4).putInt(1).putInt(nestedOffset);
                extra.writeBytes(ifd((Map<Integer, Object>) nested, nestedOffset));
            } else {
                throw new IllegalArgumentException("Tipo EXIF não suportado: " + value);
            }
        }
        directory.putInt(0);
        return concat(directory.array(), extra.toByteArray());
    }

    public static byte[] sha1(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-1").digest(data);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private static byte[] encode(BufferedImage image, float quality) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream stream = new MemoryCacheImageOutputStream(output)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.setOutput(stream);
            writer.write(null, new IIOImage(image, null, null), param);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } finally {
            writer.dispose();
        }
        return output.toByteArray();
    }

    /** Insere o segmento logo após SOI e o APP0 JFIF, se existir. */
    private static byte[] insertSegment(byte[] jpeg, int marker, byte[] payload) {
        int position = 2;
        if ((jpeg[2] & 0xFF) == 0xFF && (jpeg[3] & 0xFF) == 0xE0) {
            position = 4 + (((jpeg[4] & 0xFF) << 8) | (jpeg[5] & 0xFF));
        }
        int length = payload.length + 2;
        byte[] segment = concat(new byte[] {(byte) 0xFF, (byte) marker, (byte) (length >> 8), (byte) length}, payload);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        output.write(jpeg, 0, position);
        output.writeBytes(segment);
        output.write(jpeg, position, jpeg.length - position);
        return output.toByteArray();
    }

    private static BufferedImage gaussianBlur(BufferedImage image, double sigma) {
        int radius = (int) Math.ceil(sigma * 3);
        float[] weights = new float[radius * 2 + 1];
        float total = 0;
        for (int i = -radius; i <= radius; i++) {
            weights[i + radius] = (float) Math.exp(-(i * i) / (2 * sigma * sigma));
            total += weights[i + radius];
        }
        for (int i = 0; i < weights.length; i++) {
            weights[i] /= total;
        }
        BufferedImage padded = new BufferedImage(image.getWidth() + 2 * radius, image.getHeight() + 2 * radius,
                BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < padded.getHeight(); y++) {
            for (int x = 0; x < padded.getWidth(); x++) {
                int sx = Math.clamp(x - radius, 0, image.getWidth() - 1);
                int sy = Math.clamp(y - radius, 0, image.getHeight() - 1);
                padded.setRGB(x, y, image.getRGB(sx, sy));
            }
        }
        BufferedImage horizontal = new ConvolveOp(new Kernel(weights.length, 1, weights), ConvolveOp.EDGE_NO_OP, null)
                .filter(padded, null);
        BufferedImage both = new ConvolveOp(new Kernel(1, weights.length, weights), ConvolveOp.EDGE_NO_OP, null)
                .filter(horizontal, null);
        BufferedImage result = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = result.createGraphics();
        graphics.drawImage(both.getSubimage(radius, radius, image.getWidth(), image.getHeight()), 0, 0, null);
        graphics.dispose();
        return result;
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            output.writeBytes(part);
        }
        return output.toByteArray();
    }
}
