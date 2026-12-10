package br.com.healplus.intake.avaliacao.validation;

import java.awt.color.CMMException;
import java.awt.color.ColorSpace;
import java.awt.color.ICC_ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.color.ProfileDataException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * Limites e verificações determinísticas dos bytes da fotografia recebida.
 * Equivalente a {@code core/image_validation.py}, com ImageIO no lugar do Pillow.
 *
 * <p>Os cabeçalhos JPEG (SOF, APP1/EXIF e APP2/ICC) são lidos diretamente, antes
 * da decodificação, para aplicar os limites de pixels sem alocar a imagem. Os
 * pixels não são alterados nem recomprimidos: size e hash continuam identificando
 * exatamente o arquivo submetido pelo cliente.
 */
public final class JpegInspector {

    public static final int MAX_IMAGE_BYTES = 10 * 1024 * 1024;
    public static final long MAX_IMAGE_PIXELS = 24_000_000L;
    public static final int MAX_IMAGE_DIMENSION = 8192;
    public static final int MAX_BASE64_LENGTH = 4 * ((MAX_IMAGE_BYTES + 2) / 3);

    /** Campos EXIF que podem identificar o paciente, o profissional ou o aparelho. */
    public static final Set<Integer> SENSITIVE_EXIF_TAGS = Set.of(34853, 315, 37500, 42032, 42033, 42037);

    private static final int EXIF_ORIENTATION = 274;
    private static final int EXIF_IFD_POINTER = 34665;
    private static final int MAX_ICC_BYTES = 1024 * 1024;
    private static final String CORRUPT = "Media.content.data não é um JPEG íntegro e decodificável";

    private JpegInspector() {
    }

    /** Dimensões e cabeçalhos relevantes extraídos do JPEG. */
    public record JpegHeader(int width, int height, int components, byte[] exif, byte[] iccProfile) {
    }

    /**
     * Decodifica o JPEG e rejeita truncamento, excesso e metadados sensíveis.
     *
     * @return largura e altura em pixels
     * @throws IllegalArgumentException com a mensagem de validação em português
     */
    public static int[] inspect(byte[] data) {
        if (data == null || data.length == 0 || data.length > MAX_IMAGE_BYTES) {
            throw new IllegalArgumentException("Media.content.data deve ter no máximo 10 MiB");
        }
        if (!startsWith(data) || !endsWithEoi(data)) {
            throw new IllegalArgumentException("Media.content.data deve conter um JPEG completo");
        }
        JpegHeader header = readHeader(data);
        if (header.width() > MAX_IMAGE_DIMENSION || header.height() > MAX_IMAGE_DIMENSION
                || (long) header.width() * header.height() > MAX_IMAGE_PIXELS) {
            throw new IllegalArgumentException("JPEG excede 8192 pixels por lado ou 24 megapixels");
        }
        if (header.components() != 3) {
            throw new IllegalArgumentException("O JPEG deve conter pixels RGB em sRGB");
        }
        ExifSummary exif = ExifSummary.parse(header.exif());
        if (exif.orientation() != 1) {
            throw new IllegalArgumentException("A orientação EXIF deve ser 1; normalize os pixels no app");
        }
        if (exif.hasSensitiveTag()) {
            throw new IllegalArgumentException("Remova GPS, proprietário e números de série do EXIF");
        }
        validateColorProfile(header.iccProfile());
        BufferedImage image = decode(data);
        if (image.getWidth() != header.width() || image.getHeight() != header.height()) {
            throw new IllegalArgumentException(CORRUPT);
        }
        return new int[] {header.width(), header.height()};
    }

    /** Decodifica com ImageIO; qualquer aviso (por exemplo dados truncados) é falha. */
    public static BufferedImage decode(byte[] data) {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("jpeg");
            if (!readers.hasNext()) {
                throw new IllegalStateException("Decodificador JPEG indisponível");
            }
            ImageReader reader = readers.next();
            List<String> warnings = new ArrayList<>();
            try {
                reader.setInput(input, true, true);
                reader.addIIOReadWarningListener((source, warning) -> warnings.add(warning));
                BufferedImage image = reader.read(0);
                if (!warnings.isEmpty() || image == null) {
                    throw new IllegalArgumentException(CORRUPT);
                }
                return image;
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException error) {
            if (error instanceof IllegalArgumentException invalid && CORRUPT.equals(invalid.getMessage())) {
                throw invalid;
            }
            throw new IllegalArgumentException(CORRUPT, error);
        }
    }

    /** Lê os segmentos até o início do scan (SOS). */
    public static JpegHeader readHeader(byte[] data) {
        try {
            int position = 2;
            int width = -1;
            int height = -1;
            int components = -1;
            byte[] exif = null;
            TreeMap<Integer, byte[]> iccChunks = new TreeMap<>();
            while (position < data.length) {
                if ((data[position] & 0xFF) != 0xFF) {
                    throw new IllegalArgumentException(CORRUPT);
                }
                while (position < data.length && (data[position] & 0xFF) == 0xFF) {
                    position++;
                }
                int marker = data[position++] & 0xFF;
                if (marker == 0xD8 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                    continue;
                }
                if (marker == 0xD9) {
                    throw new IllegalArgumentException(CORRUPT);
                }
                int length = u16(data, position);
                if (length < 2 || position + length > data.length) {
                    throw new IllegalArgumentException(CORRUPT);
                }
                int payload = position + 2;
                int payloadLength = length - 2;
                if (marker == 0xE1 && exif == null && matches(data, payload, payloadLength, "Exif\0\0")) {
                    exif = slice(data, payload + 6, payloadLength - 6);
                } else if (marker == 0xE2 && matches(data, payload, payloadLength, "ICC_PROFILE\0")
                        && payloadLength >= 14) {
                    int sequence = data[payload + 12] & 0xFF;
                    iccChunks.put(sequence, slice(data, payload + 14, payloadLength - 14));
                } else if (isStartOfFrame(marker)) {
                    if (payloadLength < 6) {
                        throw new IllegalArgumentException(CORRUPT);
                    }
                    height = u16(data, payload + 1);
                    width = u16(data, payload + 3);
                    components = data[payload + 5] & 0xFF;
                } else if (marker == 0xDA) {
                    break;
                }
                position += length;
            }
            if (width <= 0 || height <= 0) {
                throw new IllegalArgumentException(CORRUPT);
            }
            byte[] icc = null;
            if (!iccChunks.isEmpty()) {
                int total = iccChunks.values().stream().mapToInt(chunk -> chunk.length).sum();
                icc = new byte[total];
                int offset = 0;
                for (byte[] chunk : iccChunks.values()) {
                    System.arraycopy(chunk, 0, icc, offset, chunk.length);
                    offset += chunk.length;
                }
            }
            return new JpegHeader(width, height, components, exif, icc);
        } catch (ArrayIndexOutOfBoundsException error) {
            throw new IllegalArgumentException(CORRUPT, error);
        }
    }

    /** Confere um ICC real e sua equivalência prática ao espaço sRGB. */
    static void validateColorProfile(byte[] profileBytes) {
        if (profileBytes == null || profileBytes.length == 0) {
            throw new IllegalArgumentException("Media.content.data requer perfil ICC sRGB incorporado");
        }
        try {
            if (profileBytes.length > MAX_ICC_BYTES) {
                throw new IllegalArgumentException("Perfil ICC excede 1 MiB");
            }
            ICC_Profile profile = ICC_Profile.getInstance(profileBytes);
            if (profile.getColorSpaceType() != ColorSpace.TYPE_RGB) {
                throw new IllegalArgumentException("O perfil ICC deve usar o espaço RGB");
            }
            // O nome do perfil não basta: verifica também a transformação de uma
            // amostra de cores, impedindo um perfil de outro espaço renomeado sRGB.
            if (!profileDescription(profile).toLowerCase(Locale.ROOT).contains("srgb")) {
                throw new IllegalArgumentException("O perfil ICC deve descrever o espaço sRGB");
            }
            ICC_ColorSpace colorSpace = new ICC_ColorSpace(profile);
            int[] levels = {0, 64, 128, 192, 255};
            for (int red : levels) {
                for (int green : levels) {
                    for (int blue : levels) {
                        float[] converted = colorSpace.toRGB(new float[] {red / 255f, green / 255f, blue / 255f});
                        int[] original = {red, green, blue};
                        for (int channel = 0; channel < 3; channel++) {
                            if (Math.abs(original[channel] - Math.round(converted[channel] * 255)) > 3) {
                                throw new IllegalArgumentException("O perfil ICC não corresponde ao espaço sRGB");
                            }
                        }
                    }
                }
            }
        } catch (IllegalArgumentException | CMMException | ProfileDataException error) {
            throw new IllegalArgumentException(
                    "Media.content.data contém perfil ICC inválido: " + error.getMessage(), error);
        }
    }

    /** Texto do tag {@code desc} (ICC v2) ou {@code mluc} (ICC v4). */
    static String profileDescription(ICC_Profile profile) {
        byte[] tag = profile.getData(ICC_Profile.icSigProfileDescriptionTag);
        if (tag == null || tag.length < 12) {
            return "";
        }
        String type = new String(tag, 0, 4, StandardCharsets.US_ASCII);
        if (type.equals("desc")) {
            int count = (int) u32(tag, 8, true);
            int length = Math.max(0, Math.min(count, tag.length - 12));
            return new String(tag, 12, length, StandardCharsets.US_ASCII).replace("\0", "");
        }
        if (type.equals("mluc") && tag.length >= 28) {
            int recordLength = (int) u32(tag, 20, true);
            int recordOffset = (int) u32(tag, 24, true);
            if (recordOffset >= 0 && recordOffset + recordLength <= tag.length) {
                return new String(tag, recordOffset, recordLength, StandardCharsets.UTF_16BE);
            }
        }
        return "";
    }

    private static boolean isStartOfFrame(int marker) {
        return marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
    }

    private static boolean startsWith(byte[] data) {
        return data.length >= 3 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF;
    }

    private static boolean endsWithEoi(byte[] data) {
        return data.length >= 2 && (data[data.length - 2] & 0xFF) == 0xFF && (data[data.length - 1] & 0xFF) == 0xD9;
    }

    private static boolean matches(byte[] data, int offset, int length, String prefix) {
        byte[] expected = prefix.getBytes(StandardCharsets.ISO_8859_1);
        if (length < expected.length) {
            return false;
        }
        for (int index = 0; index < expected.length; index++) {
            if (data[offset + index] != expected[index]) {
                return false;
            }
        }
        return true;
    }

    private static byte[] slice(byte[] data, int offset, int length) {
        byte[] result = new byte[Math.max(0, length)];
        System.arraycopy(data, offset, result, 0, result.length);
        return result;
    }

    private static int u16(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    static long u32(byte[] data, int offset, boolean bigEndian) {
        if (bigEndian) {
            return ((long) (data[offset] & 0xFF) << 24) | ((data[offset + 1] & 0xFF) << 16)
                    | ((data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
        }
        return ((long) (data[offset + 3] & 0xFF) << 24) | ((data[offset + 2] & 0xFF) << 16)
                | ((data[offset + 1] & 0xFF) << 8) | (data[offset] & 0xFF);
    }

    /** Leitura mínima de TIFF/EXIF: orientação e presença de campos sensíveis em IFD0 e Exif IFD. */
    record ExifSummary(int orientation, boolean hasSensitiveTag) {

        static ExifSummary parse(byte[] tiff) {
            if (tiff == null || tiff.length == 0) {
                return new ExifSummary(1, false);
            }
            try {
                boolean bigEndian;
                if (tiff[0] == 'M' && tiff[1] == 'M') {
                    bigEndian = true;
                } else if (tiff[0] == 'I' && tiff[1] == 'I') {
                    bigEndian = false;
                } else {
                    throw new IllegalArgumentException(CORRUPT);
                }
                if (u16(tiff, 2, bigEndian) != 42) {
                    throw new IllegalArgumentException(CORRUPT);
                }
                int orientation = 1;
                boolean sensitive = false;
                long exifOffset = -1;
                int ifd0 = (int) u32(tiff, 4, bigEndian);
                int count = u16(tiff, ifd0, bigEndian);
                for (int index = 0; index < count; index++) {
                    int entry = ifd0 + 2 + index * 12;
                    int tag = u16(tiff, entry, bigEndian);
                    int type = u16(tiff, entry + 2, bigEndian);
                    if (SENSITIVE_EXIF_TAGS.contains(tag)) {
                        sensitive = true;
                    }
                    if (tag == EXIF_ORIENTATION) {
                        orientation = (int) (type == 4 ? u32(tiff, entry + 8, bigEndian) : u16(tiff, entry + 8, bigEndian));
                    } else if (tag == EXIF_IFD_POINTER) {
                        exifOffset = u32(tiff, entry + 8, bigEndian);
                    }
                }
                if (exifOffset > 0) {
                    int nested = (int) exifOffset;
                    int nestedCount = u16(tiff, nested, bigEndian);
                    for (int index = 0; index < nestedCount; index++) {
                        if (SENSITIVE_EXIF_TAGS.contains(u16(tiff, nested + 2 + index * 12, bigEndian))) {
                            sensitive = true;
                        }
                    }
                }
                return new ExifSummary(orientation, sensitive);
            } catch (ArrayIndexOutOfBoundsException error) {
                throw new IllegalArgumentException(CORRUPT, error);
            }
        }

        private static int u16(byte[] data, int offset, boolean bigEndian) {
            return bigEndian
                    ? ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF)
                    : ((data[offset + 1] & 0xFF) << 8) | (data[offset] & 0xFF);
        }
    }
}
