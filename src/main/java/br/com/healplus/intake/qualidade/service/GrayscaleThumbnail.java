package br.com.healplus.intake.qualidade.service;

import java.awt.image.BufferedImage;
import java.awt.image.Raster;

/**
 * Luminância e miniatura em escala de cinza reproduzindo o Pillow usado na
 * versão Python: {@code convert("L")} (ITU-R 601-2 em ponto fixo) seguido de
 * {@code thumbnail((512, 512), LANCZOS)} com {@code reducing_gap=2.0}, isto é,
 * redução por média em blocos inteiros e depois Lanczos-3 separável em ponto fixo.
 *
 * <p>A decodificação JPEG (ImageIO × libjpeg do Pillow) ainda pode diferir em
 * poucos níveis de cinza; os limiares técnicos permanecem os mesmos.
 */
final class GrayscaleThumbnail {

    private static final int PRECISION_BITS = 32 - 8 - 2;
    private static final double LANCZOS_SUPPORT = 3.0;
    private static final double REDUCING_GAP = 2.0;

    private GrayscaleThumbnail() {
    }

    /** Imagem de 8 bits por pixel, linha a linha. */
    record Gray(int width, int height, int[] pixels) {
    }

    /** {@code Image.convert("L")}: L = R * 299/1000 + G * 587/1000 + B * 114/1000, arredondado. */
    static Gray luminance(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int[] gray = new int[width * height];
        Raster raster = image.getRaster();
        if (raster.getNumBands() == 1) {
            raster.getPixels(0, 0, width, height, gray);
            return new Gray(width, height, gray);
        }
        int[] rgb = image.getRGB(0, 0, width, height, null, 0, width);
        for (int index = 0; index < rgb.length; index++) {
            int red = (rgb[index] >> 16) & 0xFF;
            int green = (rgb[index] >> 8) & 0xFF;
            int blue = rgb[index] & 0xFF;
            gray[index] = (red * 19595 + green * 38470 + blue * 7471 + 0x8000) >>> 16;
        }
        return new Gray(width, height, gray);
    }

    /** {@code Image.thumbnail((max, max), LANCZOS)}: preserva proporção e nunca amplia. */
    static Gray thumbnail(Gray source, int max) {
        int width = source.width();
        int height = source.height();
        if (max >= width && max >= height) {
            return source;
        }
        double aspect = (double) width / height;
        int targetWidth = max;
        int targetHeight = max;
        if ((double) targetWidth / targetHeight >= aspect) {
            int y = targetHeight;
            targetWidth = roundAspect(y * aspect, n -> Math.abs(aspect - (double) n / y));
        } else {
            int x = targetWidth;
            targetHeight = roundAspect(x / aspect, n -> n == 0 ? 0 : Math.abs(aspect - (double) x / n));
        }
        if (targetWidth == width && targetHeight == height) {
            return source;
        }
        return resize(source, targetWidth, targetHeight);
    }

    private static int roundAspect(double number, java.util.function.IntToDoubleFunction key) {
        int floor = (int) Math.floor(number);
        int ceil = (int) Math.ceil(number);
        int best = key.applyAsDouble(floor) <= key.applyAsDouble(ceil) ? floor : ceil;
        return Math.max(best, 1);
    }

    /** {@code Image.resize(size, LANCZOS, reducing_gap=2.0)}. */
    static Gray resize(Gray source, int width, int height) {
        double box0 = 0;
        double box1 = 0;
        double box2 = source.width();
        double box3 = source.height();
        int factorX = Math.max(1, (int) ((box2 - box0) / width / REDUCING_GAP));
        int factorY = Math.max(1, (int) ((box3 - box1) / height / REDUCING_GAP));
        Gray image = source;
        if (factorX > 1 || factorY > 1) {
            image = reduce(source, factorX, factorY);
            box2 = box2 / factorX;
            box3 = box3 / factorY;
        }
        if (width != image.width() || box0 != 0 || box2 != image.width()) {
            image = horizontal(image, width, box0, box2);
        }
        if (height != image.height() || box1 != 0 || box3 != image.height()) {
            image = vertical(image, height, box1, box3);
        }
        return image;
    }

    /** {@code Image.reduce}: média arredondada de blocos, com blocos parciais nas bordas. */
    static Gray reduce(Gray source, int factorX, int factorY) {
        int width = (source.width() + factorX - 1) / factorX;
        int height = (source.height() + factorY - 1) / factorY;
        int[] pixels = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int sum = 0;
                int count = 0;
                for (int dy = 0; dy < factorY && y * factorY + dy < source.height(); dy++) {
                    int row = (y * factorY + dy) * source.width();
                    for (int dx = 0; dx < factorX && x * factorX + dx < source.width(); dx++) {
                        sum += source.pixels()[row + x * factorX + dx];
                        count++;
                    }
                }
                pixels[y * width + x] = (sum + count / 2) / count;
            }
        }
        return new Gray(width, height, pixels);
    }

    private static Gray horizontal(Gray source, int width, double in0, double in1) {
        Coefficients coefficients = Coefficients.compute(source.width(), in0, in1, width);
        int[] pixels = new int[width * source.height()];
        for (int y = 0; y < source.height(); y++) {
            int row = y * source.width();
            for (int x = 0; x < width; x++) {
                long sum = 1L << (PRECISION_BITS - 1);
                int start = coefficients.bounds[x * 2];
                int size = coefficients.bounds[x * 2 + 1];
                for (int k = 0; k < size; k++) {
                    sum += (long) source.pixels()[row + start + k] * coefficients.weights[x * coefficients.kernelSize + k];
                }
                pixels[y * width + x] = clip8(sum);
            }
        }
        return new Gray(width, source.height(), pixels);
    }

    private static Gray vertical(Gray source, int height, double in0, double in1) {
        Coefficients coefficients = Coefficients.compute(source.height(), in0, in1, height);
        int width = source.width();
        int[] pixels = new int[width * height];
        for (int y = 0; y < height; y++) {
            int start = coefficients.bounds[y * 2];
            int size = coefficients.bounds[y * 2 + 1];
            for (int x = 0; x < width; x++) {
                long sum = 1L << (PRECISION_BITS - 1);
                for (int k = 0; k < size; k++) {
                    sum += (long) source.pixels()[(start + k) * width + x]
                            * coefficients.weights[y * coefficients.kernelSize + k];
                }
                pixels[y * width + x] = clip8(sum);
            }
        }
        return new Gray(width, height, pixels);
    }

    private static int clip8(long value) {
        long shifted = value >> PRECISION_BITS;
        return (int) Math.max(0, Math.min(255, shifted));
    }

    private static double sinc(double x) {
        if (x == 0.0) {
            return 1.0;
        }
        x = x * Math.PI;
        return Math.sin(x) / x;
    }

    private static double lanczos(double x) {
        if (-3.0 <= x && x < 3.0) {
            return sinc(x) * sinc(x / 3);
        }
        return 0.0;
    }

    /** {@code precompute_coeffs} e {@code normalize_coeffs_8bpc} de {@code Resample.c}. */
    private record Coefficients(int kernelSize, int[] bounds, int[] weights) {

        static Coefficients compute(int inSize, double in0, double in1, int outSize) {
            double scale = (in1 - in0) / outSize;
            double filterScale = Math.max(scale, 1.0);
            double support = LANCZOS_SUPPORT * filterScale;
            int kernelSize = (int) Math.ceil(support) * 2 + 1;
            int[] bounds = new int[outSize * 2];
            int[] weights = new int[outSize * kernelSize];
            double[] k = new double[kernelSize];
            for (int xx = 0; xx < outSize; xx++) {
                double center = in0 + (xx + 0.5) * scale;
                double ww = 0.0;
                double ss = 1.0 / filterScale;
                int xmin = (int) (center - support + 0.5);
                if (xmin < 0) {
                    xmin = 0;
                }
                int xmax = (int) (center + support + 0.5);
                if (xmax > inSize) {
                    xmax = inSize;
                }
                xmax -= xmin;
                for (int x = 0; x < xmax; x++) {
                    double w = lanczos((x + xmin - center + 0.5) * ss);
                    k[x] = w;
                    ww += w;
                }
                for (int x = 0; x < xmax; x++) {
                    if (ww != 0.0) {
                        k[x] /= ww;
                    }
                }
                for (int x = 0; x < kernelSize; x++) {
                    double value = x < xmax ? k[x] : 0.0;
                    weights[xx * kernelSize + x] = (int) (value < 0
                            ? -0.5 + value * (1 << PRECISION_BITS)
                            : 0.5 + value * (1 << PRECISION_BITS));
                }
                bounds[xx * 2] = xmin;
                bounds[xx * 2 + 1] = xmax;
            }
            return new Coefficients(kernelSize, bounds, weights);
        }
    }
}
