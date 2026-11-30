package com.app.leelo.util;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class HybridBookContent {
    private static final String PREFIX = "LELO_BOOK_V1\n";

    private HybridBookContent() {
    }

    public static String encode(List<Block> blocks) throws JSONException {
        JSONArray jsonBlocks = new JSONArray();
        for (Block block : blocks) {
            JSONObject jsonBlock = new JSONObject();
            if (block.isImage()) {
                jsonBlock.put("type", "image");
                jsonBlock.put("path", block.imagePath);
            } else {
                jsonBlock.put("type", "text");
                jsonBlock.put("text", block.text);
            }
            jsonBlocks.put(jsonBlock);
        }
        return PREFIX + jsonBlocks;
    }

    public static List<Block> decode(String content) throws JSONException {
        if (content == null || !content.startsWith(PREFIX)) {
            return Collections.singletonList(Block.text(content == null ? "" : content));
        }

        JSONArray jsonBlocks = new JSONArray(content.substring(PREFIX.length()));
        List<Block> blocks = new ArrayList<>(jsonBlocks.length());
        for (int i = 0; i < jsonBlocks.length(); i++) {
            JSONObject jsonBlock = jsonBlocks.getJSONObject(i);
            if ("image".equals(jsonBlock.optString("type"))) {
                String path = jsonBlock.getString("path");
                if (!path.isEmpty()) {
                    blocks.add(Block.image(path));
                }
            } else {
                String text = jsonBlock.optString("text");
                if (!text.trim().isEmpty()) {
                    blocks.add(Block.text(text));
                }
            }
        }
        return blocks;
    }

    public static final class Block {
        public final String text;
        public final String imagePath;

        private Block(String text, String imagePath) {
            this.text = text;
            this.imagePath = imagePath;
        }

        public static Block text(String text) {
            return new Block(text, null);
        }

        public static Block image(String imagePath) {
            return new Block(null, imagePath);
        }

        public boolean isImage() {
            return imagePath != null;
        }
    }
}
