package dev.local.clipvault;

import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;

final class VideoCover {
    private static final int MAX_SIDE = 480;

    private VideoCover() {}

    static Bitmap load(Vault vault, String id) throws Exception {
        return load(vault.videoCoverSource(id));
    }

    static Bitmap load(EncryptedMedia.Reader source) throws Exception {
        try (source) {
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try {
                retriever.setDataSource(source);
                String duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (duration == null) return null;
                long millis = Long.parseLong(duration);
                if (millis <= 0 || millis > Long.MAX_VALUE / 1000) return null;
                long quarter = millis * 250;
                for (long time : new long[]{quarter * 2, quarter, quarter * 3}) {
                    if (Thread.currentThread().isInterrupted()) return null;
                    Bitmap frame = retriever.getScaledFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST,
                            MAX_SIDE, MAX_SIDE);
                    if (frame == null) continue;
                    if (!nearlyBlack(frame)) return frame;
                    frame.recycle();
                }
                return null;
            } finally {
                retriever.release();
            }
        }
    }

    private static boolean nearlyBlack(Bitmap frame) {
        int dark = 0;
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                int color = frame.getPixel((2 * x + 1) * frame.getWidth() / 16,
                        (2 * y + 1) * frame.getHeight() / 16);
                if ((color & 0xff) < 25 && ((color >> 8) & 0xff) < 25 && ((color >> 16) & 0xff) < 25) dark++;
            }
        }
        return dark >= 60;
    }
}
