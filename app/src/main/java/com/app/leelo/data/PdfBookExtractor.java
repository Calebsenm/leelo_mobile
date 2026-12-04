package com.app.leelo.data;

import android.graphics.Bitmap;
import com.app.leelo.util.HybridBookContent;
import com.tom_roush.pdfbox.contentstream.operator.Operator;
import com.tom_roush.pdfbox.cos.COSBase;
import com.tom_roush.pdfbox.cos.COSName;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.pdmodel.graphics.PDXObject;
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import com.tom_roush.pdfbox.text.TextPosition;
import com.tom_roush.pdfbox.util.Matrix;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class PdfBookExtractor {
    private static final float MIN_IMAGE_SIZE = 50f;

    private PdfBookExtractor() {
    }

    public static String extract(InputStream inputStream, File imageDirectory)
            throws IOException, org.json.JSONException {
        List<HybridBookContent.Block> blocks = new ArrayList<>();
        Set<String> seenImages = new HashSet<>();
        try (PDDocument document = PDDocument.load(inputStream)) {
            PositionedPdfStripper stripper = new PositionedPdfStripper(imageDirectory, seenImages);
            stripper.setSortByPosition(true);
            stripper.getText(document);
            blocks.addAll(stripper.blocks);
        }

        boolean hasText = false;
        for (HybridBookContent.Block block : blocks) {
            if (!block.isImage() && !block.text.trim().isEmpty()) {
                hasText = true;
                break;
            }
        }
        if (!hasText) {
            throw new IOException("El PDF no contiene texto legible");
        }
        return HybridBookContent.encode(blocks);
    }

    private static final class PositionedPdfStripper extends PDFTextStripper {
        private final File imageDirectory;
        private final Set<String> seenImages;
        private final List<PlacedBlock> pageBlocks = new ArrayList<>();
        private final List<HybridBookContent.Block> blocks = new ArrayList<>();
        private float pageHeight;
        private int imageIndex;

        private PositionedPdfStripper(File imageDirectory, Set<String> seenImages) throws IOException {
            this.imageDirectory = imageDirectory;
            this.seenImages = seenImages;
            setSpacingTolerance(0.4f);
            setAverageCharTolerance(0.25f);
        }

        @Override
        public void processPage(PDPage page) throws IOException {
            pageHeight = page.getMediaBox().getHeight();
            pageBlocks.clear();
            super.processPage(page);
            appendPageBlocks();
        }

        @Override
        protected void writeString(String text, List<TextPosition> textPositions) {
            if (text == null || text.trim().isEmpty() || textPositions == null || textPositions.isEmpty()) {
                return;
            }
            float y = textPositions.get(0).getYDirAdj();
            float lineHeight = 1f;
            for (TextPosition position : textPositions) {
                lineHeight = Math.max(lineHeight, position.getHeightDir());
            }
            pageBlocks.add(PlacedBlock.text(y, lineHeight, text.trim()));
        }

        @Override
        protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
            if ("Do".equals(operator.getName()) && operands != null && !operands.isEmpty()
                    && operands.get(0) instanceof COSName && getResources() != null) {
                PDXObject xObject = getResources().getXObject((COSName) operands.get(0));
                if (xObject instanceof PDImageXObject) {
                    addImage((PDImageXObject) xObject);
                }
            }
            super.processOperator(operator, operands);
        }

        private void addImage(PDImageXObject image) throws IOException {
            Matrix matrix = getGraphicsState().getCurrentTransformationMatrix();
            float width = Math.abs(matrix.getScaleX());
            float height = Math.abs(matrix.getScaleY());
            if (width < MIN_IMAGE_SIZE || height < MIN_IMAGE_SIZE) {
                return;
            }

            Bitmap bitmap = image.getImage();
            if (bitmap == null || bitmap.getWidth() < 50 || bitmap.getHeight() < 50) {
                return;
            }

            ByteArrayOutputStream imageBytes = new ByteArrayOutputStream();
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, imageBytes)) {
                throw new IOException("No se pudo procesar una ilustración del PDF");
            }
            byte[] bytes = imageBytes.toByteArray();
            String hash = sha256(bytes);
            if (!seenImages.add(hash)) {
                return;
            }

            if (!imageDirectory.exists() && !imageDirectory.mkdirs()) {
                throw new IOException("No se pudo preparar el almacenamiento de ilustraciones");
            }
            String fileName = String.format(java.util.Locale.ROOT, "image-%04d.png", ++imageIndex);
            File imageFile = new File(imageDirectory, fileName);
            try (FileOutputStream output = new FileOutputStream(imageFile)) {
                output.write(bytes);
            }

            float y = pageHeight - matrix.getTranslateY() - height;
            String relativePath = "pdf-books/" + imageDirectory.getName() + "/" + fileName;
            pageBlocks.add(PlacedBlock.image(y, relativePath));
        }

        private void appendPageBlocks() {
            Collections.sort(pageBlocks, Comparator.comparingDouble(block -> block.y));
            StringBuilder paragraph = new StringBuilder();
            float lastY = 0f;
            float lastHeight = 1f;
            for (PlacedBlock block : pageBlocks) {
                if (block.imagePath != null) {
                    flushParagraph(paragraph);
                    blocks.add(HybridBookContent.Block.image(block.imagePath));
                    continue;
                }

                float gap = block.y - lastY;
                if (paragraph.length() > 0 && gap > Math.max(12f, lastHeight * 1.7f)) {
                    flushParagraph(paragraph);
                }
                if (paragraph.length() > 0) {
                    paragraph.append(' ');
                }
                paragraph.append(block.text);
                lastY = block.y;
                lastHeight = block.height;
            }
            flushParagraph(paragraph);
        }

        private void flushParagraph(StringBuilder paragraph) {
            if (paragraph.length() > 0) {
                String text = paragraph.toString();
                if (!blocks.isEmpty()) {
                    HybridBookContent.Block previous = blocks.get(blocks.size() - 1);
                    if (!previous.isImage() && needsContinuation(previous.text, text)) {
                        blocks.set(blocks.size() - 1,
                                HybridBookContent.Block.text(previous.text + " " + text));
                        paragraph.setLength(0);
                        return;
                    }
                }
                blocks.add(HybridBookContent.Block.text(text));
                paragraph.setLength(0);
            }
        }

        private boolean needsContinuation(String previous, String next) {
            if (previous.isEmpty() || next.isEmpty()) {
                return false;
            }
            char last = previous.charAt(previous.length() - 1);
            return Character.isLowerCase(next.charAt(0))
                    && last != '.' && last != '!' && last != '?' && last != '\u2026';
        }

        private static String sha256(byte[] bytes) throws IOException {
            try {
                byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
                StringBuilder hex = new StringBuilder(digest.length * 2);
                for (byte value : digest) {
                    hex.append(String.format(java.util.Locale.ROOT, "%02x", value & 0xff));
                }
                return hex.toString();
            } catch (NoSuchAlgorithmException e) {
                throw new IOException("No se pudo identificar una ilustración del PDF", e);
            }
        }
    }

    private static final class PlacedBlock {
        private final float y;
        private final float height;
        private final String text;
        private final String imagePath;

        private PlacedBlock(float y, float height, String text, String imagePath) {
            this.y = y;
            this.height = height;
            this.text = text;
            this.imagePath = imagePath;
        }

        private static PlacedBlock text(float y, float height, String text) {
            return new PlacedBlock(y, height, text, null);
        }

        private static PlacedBlock image(float y, String path) {
            return new PlacedBlock(y, 0f, null, path);
        }
    }
}
