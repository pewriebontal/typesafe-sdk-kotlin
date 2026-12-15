package net.bontal.typesafesdk;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.fail;

public final class ImageInteropTest {
    @Test
    public void fileReadErrorsAreChecked() throws IOException {
        Path missing = Files.createTempFile("typesafe-image", ".png");
        Files.delete(missing);
        try {
            Image.fromFile(missing.toString());
        } catch (IOException expected) {
            return;
        }
        fail("Expected an I/O error");
    }

    @Test
    public void imageSnapshotsCannotBeEditedThroughJava() {
        Image a = Image.fromBase64("/9j/2Q==");
        Image b = Image.fromBase64("iVBORw0KGgoAAAAN");
        SystemOneRequest.Builder builder = SystemOneRequest.builder();
        ImageReference reference = builder.image(a);
        SystemOneRequest request = builder.state(reference + " and b").putImage("b", b)
                .putQuestion("q", NoulQuestion.builder().instructions("Compare both").build())
                .build();
        int hash = request.hashCode();
        assertThrows(UnsupportedOperationException.class, () -> request.getImages().clear());
        assertThrows(UnsupportedOperationException.class, () -> request.getImages().remove("b"));
        assertThrows(UnsupportedOperationException.class,
                () -> request.getImages().entrySet().iterator().next().setValue(b));
        assertEquals(2, request.getImages().size());
        assertEquals(hash, request.hashCode());
    }

    @Test
    public void readsFilesAndBuildsImageRequests() throws Exception {
        for (String format : new String[] {"png", "jpg"}) {
            Path file = Files.createTempFile("typesafe-image", "." + format);
            try {
                ImageIO.write(new BufferedImage(280, 280, BufferedImage.TYPE_INT_RGB), format, file.toFile());
                Image image = Image.fromFile(file.toString());
                assertArrayEquals(Files.readAllBytes(file), image.toByteArray());
                SystemOneRequest request = SystemOneRequest.builder()
                        .state(image)
                        .putQuestion("mug", NoulQuestion.builder().instructions("Is there a mug?").build())
                        .build();
                assertEquals(1, request.getImages().size());
                assertEquals(Boolean.TRUE, RequestOptions.builder().images(true).build().getImages());
            } finally {
                Files.deleteIfExists(file);
            }
        }
    }
}
