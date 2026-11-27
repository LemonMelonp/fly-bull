package cn.iocoder.yudao.imageworker;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 参考图缩放策略：长边超限缩小并转 JPEG，小图保持原字节。 */
class ReferenceImageShrinkTest {

    private final GeminiClient client = new GeminiClient(new WorkerProperties(), new ObjectMapper());

    @Test
    void oversizedImageIsScaledToMaxEdgeAndReencodedAsJpeg() throws Exception {
        GeneratedAsset asset = client.shrinkReference(png(3000, 2000));

        assertEquals("image/jpeg", asset.mime());
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(asset.bytes()));
        assertEquals(2048, decoded.getWidth());
        assertEquals(1365, decoded.getHeight());
        assertEquals(2048, Math.max(decoded.getWidth(), decoded.getHeight()));
    }

    @Test
    void smallImageKeepsOriginalBytes() throws Exception {
        byte[] original = png(800, 600);

        GeneratedAsset asset = client.shrinkReference(original);

        assertEquals("image/png", asset.mime());
        assertArrayEquals(original, asset.bytes());
    }

    @Test
    void transparentImageIsFlattenedOnWhiteBackground() throws Exception {
        BufferedImage source = new BufferedImage(2600, 2600, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = source.createGraphics();
        graphics.setColor(new Color(0, 0, 0, 0));
        graphics.fillRect(0, 0, source.getWidth(), source.getHeight());
        graphics.dispose();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(source, "png", output);

        GeneratedAsset asset = client.shrinkReference(output.toByteArray());

        assertEquals("image/jpeg", asset.mime());
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(asset.bytes()));
        assertEquals(2048, decoded.getWidth());
        // 透明区域合成白底，避免 JPEG 出现黑块。
        assertEquals(0xFFFFFF, decoded.getRGB(10, 10) & 0xFFFFFF);
    }

    @Test
    void nonImageContentIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> client.shrinkReference("not-an-image".getBytes()));
    }

    private static byte[] png(int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.ORANGE);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        return output.toByteArray();
    }
}
