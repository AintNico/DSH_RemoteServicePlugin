package com.aint.dshremote.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.View;
import android.view.Window;
import android.widget.ImageView;
import android.widget.TextView;

import com.aint.dshremote.MainActivity;
import com.aint.dshremote.R;
import com.aint.dshremote.ShareProvider;
import com.aint.dshremote.ui.widget.SquircleButton;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Locale;

/**
 * Shared image viewer: full-screen dialog with save and share actions.
 *
 * Both chat attachments and workspace files come here as raw bytes, so the same dialog and the
 * same save path work for either source.
 */
public final class ImagePreview {

    private ImagePreview() {
    }

    public static boolean isImageName(String name) {
        String ext = extensionOf(name);
        return ext.equals("jpg") || ext.equals("jpeg") || ext.equals("png")
                || ext.equals("gif") || ext.equals("webp") || ext.equals("bmp")
                || ext.equals("heic") || ext.equals("heif");
    }

    public static String mimeOfName(String name) {
        switch (extensionOf(name)) {
            case "jpg":
            case "jpeg":
                return "image/jpeg";
            case "png":
                return "image/png";
            case "gif":
                return "image/gif";
            case "webp":
                return "image/webp";
            case "bmp":
                return "image/bmp";
            case "heic":
            case "heif":
                return "image/heic";
            default:
                return "image/*";
        }
    }

    /** Makes sure the saved file carries an extension so galleries and share targets see it. */
    public static String ensureFileName(String name, String mime, String fallbackBase) {
        String cleaned = UiKit.safeFileName(name == null ? "" : name);
        if (cleaned.equals("file") || cleaned.isEmpty()) {
            cleaned = fallbackBase == null || fallbackBase.isEmpty() ? "image" : fallbackBase;
        }
        if (extensionOf(cleaned).isEmpty()) {
            String ext = extensionForMime(mime);
            cleaned = cleaned + "." + ext;
        }
        return cleaned;
    }

    public static void show(ScreenHost host, byte[] bytes, String name, String mime) {
        Activity activity = host.activity();
        Bitmap bitmap = decodePreview(activity, bytes);
        if (bitmap == null) {
            UiKit.toast(activity, "无法解开这张图片");
            return;
        }

        Dialog dialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        View root = activity.getLayoutInflater().inflate(R.layout.dialog_image_preview, null, false);
        TextView title = root.findViewById(R.id.preview_title);
        ImageView image = root.findViewById(R.id.preview_image);
        SquircleButton save = root.findViewById(R.id.preview_save);
        SquircleButton share = root.findViewById(R.id.preview_share);
        SquircleButton close = root.findViewById(R.id.preview_close);

        title.setText(name);
        image.setImageBitmap(bitmap);

        dialog.setContentView(root);
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT);
            window.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        }

        close.setOnClickListener(v -> dialog.dismiss());
        share.setOnClickListener(v -> share(host, bytes, name, mime));
        save.setOnClickListener(v -> {
            save.setEnabled(false);
            host.io().execute(() -> {
                try {
                    String saved = saveImage(activity, bytes, name, mime);
                    host.main().post(() -> {
                        save.setEnabled(true);
                        String where = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                                ? "相册/DSH/" : "应用图片目录/DSH/";
                        UiKit.toast(activity, "已保存到 " + where + saved);
                    });
                } catch (Exception exception) {
                    host.main().post(() -> {
                        save.setEnabled(true);
                        UiKit.toast(activity, "保存失败：" + host.friendly(exception));
                    });
                }
            });
        });
    }

    /** Writes the original bytes into the gallery (Android 10+) or the app's picture folder. */
    public static String saveImage(Activity activity, byte[] bytes, String name, String mime)
            throws Exception {
        String fileName = ensureFileName(name, mime, "image");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, mime == null ? "image/*" : mime);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/DSH");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
            Uri uri = activity.getContentResolver()
                    .insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) {
                throw new Exception("无法创建图片文件");
            }
            try (OutputStream out = activity.getContentResolver().openOutputStream(uri)) {
                if (out == null) {
                    throw new Exception("无法写入图片文件");
                }
                out.write(bytes);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Images.Media.IS_PENDING, 0);
            activity.getContentResolver().update(uri, done, null, null);
        } else {
            File dir = new File(activity.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "DSH");
            if (!dir.exists() && !dir.mkdirs()) {
                throw new Exception("无法创建图片目录");
            }
            File file = new File(dir, fileName);
            try (OutputStream out = new FileOutputStream(file)) {
                out.write(bytes);
            }
        }
        return fileName;
    }

    private static void share(ScreenHost host, byte[] bytes, String name, String mime) {
        Activity activity = host.activity();
        try {
            String fileName = ensureFileName(name, mime, "image");
            File file = new File(ShareProvider.shareDirectory(activity), fileName);
            try (OutputStream out = new FileOutputStream(file)) {
                out.write(bytes);
            }
            Uri uri = ShareProvider.uriFor(activity, file);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType(mime == null || mime.isEmpty() ? "image/*" : mime);
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent chooser = Intent.createChooser(send, "分享图片");
            chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,
                    new ComponentName[] { new ComponentName(activity, MainActivity.class) });
            activity.startActivity(chooser);
        } catch (Exception exception) {
            UiKit.toast(activity, "分享失败：" + host.friendly(exception));
        }
    }

    /** Decodes at a sample size that fits the screen; the original bytes are kept for saving. */
    private static Bitmap decodePreview(Activity activity, byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        int maxWidth = activity.getResources().getDisplayMetrics().widthPixels;
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= maxWidth) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }

    private static String extensionOf(String name) {
        if (name == null) {
            return "";
        }
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).toLowerCase(Locale.US);
    }

    private static String extensionForMime(String mime) {
        if (mime == null) {
            return "png";
        }
        String lower = mime.toLowerCase(Locale.US);
        if (lower.contains("jpeg") || lower.contains("jpg")) {
            return "jpg";
        }
        if (lower.contains("gif")) {
            return "gif";
        }
        if (lower.contains("webp")) {
            return "webp";
        }
        if (lower.contains("bmp")) {
            return "bmp";
        }
        if (lower.contains("heic") || lower.contains("heif")) {
            return "heic";
        }
        return "png";
    }
}
