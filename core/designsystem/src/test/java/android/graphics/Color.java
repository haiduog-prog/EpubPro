package android.graphics;

/**
 * Bản thay thế CHỈ dùng cho unit test JVM của module này.
 *
 * <p>{@code androidx.core.graphics.ColorUtils} gọi các hàm tĩnh của {@code android.graphics.Color}, trong khi
 * android.jar dùng cho unit test chỉ có thân hàm ném lỗi "not mocked" và dự án không có Robolectric.
 * Lớp này đứng trước android.jar trên classpath test nên được nạp thay, với phép tách/ghép kênh thật.</p>
 */
public class Color {

    /**
     * @param color Màu ARGB 32 bit.
     * @return Kênh alpha 0..255.
     */
    public static int alpha(int color) {
        return color >>> 24;
    }

    /**
     * @param color Màu ARGB 32 bit.
     * @return Kênh đỏ 0..255.
     */
    public static int red(int color) {
        return (color >> 16) & 0xFF;
    }

    /**
     * @param color Màu ARGB 32 bit.
     * @return Kênh lục 0..255.
     */
    public static int green(int color) {
        return (color >> 8) & 0xFF;
    }

    /**
     * @param color Màu ARGB 32 bit.
     * @return Kênh lam 0..255.
     */
    public static int blue(int color) {
        return color & 0xFF;
    }

    /**
     * @param red Kênh đỏ 0..255.
     * @param green Kênh lục 0..255.
     * @param blue Kênh lam 0..255.
     * @return Màu ARGB đục.
     */
    public static int rgb(int red, int green, int blue) {
        return argb(0xFF, red, green, blue);
    }

    /**
     * @param alpha Kênh alpha 0..255.
     * @param red Kênh đỏ 0..255.
     * @param green Kênh lục 0..255.
     * @param blue Kênh lam 0..255.
     * @return Màu ARGB 32 bit.
     */
    public static int argb(int alpha, int red, int green, int blue) {
        return (alpha << 24) | (red << 16) | (green << 8) | blue;
    }
}
