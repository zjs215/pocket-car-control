package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class WearDialStudioCapsulePreviewTest {

    @Test
    public void capsuleControlLayoutAdaptsHeightSymmetricallyCentersAndScalesConcentricOrb() {
        float d = 3.0f;
        float availH = 92.0f * d;

        WearDialStudioModel.CapsuleControlLayoutSpec hero2 =
                WearDialStudioModel.resolveCapsuleControlLayout(2, availH, d);
        WearDialStudioModel.CapsuleControlLayoutSpec trio3 =
                WearDialStudioModel.resolveCapsuleControlLayout(3, availH, d);
        WearDialStudioModel.CapsuleControlLayoutSpec quad4 =
                WearDialStudioModel.resolveCapsuleControlLayout(4, availH, d);
        WearDialStudioModel.CapsuleControlLayoutSpec five5 =
                WearDialStudioModel.resolveCapsuleControlLayout(5, availH, d);

        assertEquals(2, hero2.shownCount());
        assertEquals(3, trio3.shownCount());
        assertEquals(4, quad4.shownCount());
        assertEquals(5, five5.shownCount());

        // Count-adaptive slot heights eliminate bottom dead space on 2-3 slot capsule bands
        assertTrue(hero2.buttonHeight() > trio3.buttonHeight());
        assertTrue(trio3.buttonHeight() > quad4.buttonHeight());
        assertTrue(quad4.buttonHeight() > five5.buttonHeight());
        assertTrue("3-slot capsule buttons must exceed legacy 16dp cap", trio3.buttonHeight() > 19.0f * d);

        // Vertical centering without overflowing availH
        WearDialStudioModel.CapsuleControlLayoutSpec[] all =
                new WearDialStudioModel.CapsuleControlLayoutSpec[] { hero2, trio3, quad4, five5 };
        for (int i = 0; i < all.length; i++) {
            WearDialStudioModel.CapsuleControlLayoutSpec spec = all[i];
            assertTrue(spec.totalHeight() <= availH + 0.01f);
            float expectedOffset = Math.max(0f, (availH - spec.totalHeight()) / 2f);
            assertEquals(expectedOffset, spec.startOffsetY(), 0.01f);
            // Concentric stadium corner radius & circular left icon orb
            assertTrue(spec.cornerRadius() >= spec.buttonHeight() * 0.40f);
            assertTrue(spec.orbDiameter() >= 7.2f * d);
            assertTrue(spec.orbDiameter() < spec.buttonHeight());
        }

        // S / M / L dialScale monotonic label scaling
        float sizeS = trio3.labelTextSize(WearDialConfig.TextScale.SMALL.factor, d);
        float sizeM = trio3.labelTextSize(WearDialConfig.TextScale.MEDIUM.factor, d);
        float sizeL = trio3.labelTextSize(WearDialConfig.TextScale.LARGE.factor, d);
        assertTrue(sizeS < sizeM);
        assertTrue(sizeM < sizeL);
    }

    @Test
    public void wearDialStudioDialogRendersCapsuleControlsWithConcentricStadiumPillsAndOrb() throws IOException {
        File sourceFile = resolveDialogSourceFile();
        assertTrue("Missing WearDialStudioDialog.java at " + sourceFile.getAbsolutePath(), sourceFile.isFile());
        String src = readUtf8File(sourceFile);

        assertTrue(
                "Capsule Screen 2 preview must use WearDialStudioModel.resolveCapsuleControlLayout",
                src.contains("WearDialStudioModel.resolveCapsuleControlLayout(count, availGridH, d)"));
        assertTrue(
                "Capsule preview must render concentric stadium pills with left frosted circular orb",
                src.contains("drawCapsuleStadiumButton("));
        assertFalse(
                "Legacy 16dp capped rectangular capsule button branch must be removed",
                src.contains("Math.min(16 * d, (availGridH - Math.max(0, shown - 1) * 2.8f * d)"));
    }

    private static File resolveDialogSourceFile() {
        String[] candidates = new String[] {
                "src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java",
                "app/src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java",
                "android/app/src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java"
        };
        for (int i = 0; i < candidates.length; i++) {
            File f = new File(candidates[i]);
            if (f.isFile()) {
                return f;
            }
        }
        return new File(candidates[0]);
    }

    private static String readUtf8File(File file) throws IOException {
        StringBuilder sb = new StringBuilder();
        FileInputStream fis = new FileInputStream(file);
        try {
            BufferedReader reader = new BufferedReader(new InputStreamReader(fis, StandardCharsets.UTF_8));
            char[] buf = new char[4096];
            int n;
            while ((n = reader.read(buf)) != -1) {
                sb.append(buf, 0, n);
            }
        } finally {
            fis.close();
        }
        return sb.toString();
    }
}
