package com.matt.babyfeeding;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.util.Base64;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.PluginCall;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Food packages: the barcode, the text on a label, and the food databases.
 * Google Play services does the scanning and reading on the phone, so the app needs no camera permission.
 */
final class Scanner {
    private static final int MOST = 2_000_000;

    private Scanner() {}

    static void scan(Activity a, PluginCall call) {
        boolean qr = call.getBoolean("qr", false);
        GmsBarcodeScannerOptions.Builder options = new GmsBarcodeScannerOptions.Builder().enableAutoZoom();
        if (qr) options.setBarcodeFormats(Barcode.FORMAT_QR_CODE);
        else options.setBarcodeFormats(Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E, Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8);
        GmsBarcodeScannerOptions o = options.build();
        GmsBarcodeScanning.getClient(a, o).startScan()
            .addOnSuccessListener(b -> call.resolve(new JSObject().put("code", b.getRawValue() == null ? "" : b.getRawValue()).put("format", b.getFormat() == Barcode.FORMAT_UPC_E ? "upc_e" : "")))
            .addOnCanceledListener(() -> call.resolve(new JSObject().put("code", "")))
            .addOnFailureListener(e -> call.reject("The scanner didn't open. The first time, Google Play services has to download it, so try again in a minute, or " + (qr ? "paste the invite instead." : "type the number under the barcode.")));
    }

    static void read(String data, PluginCall call) {
        Bitmap photo;
        try {
            byte[] jpeg = Base64.decode(data, Base64.DEFAULT);
            photo = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        } catch (IllegalArgumentException e) { photo = null; }
        if (photo == null) { call.reject("That photo could not be opened."); return; }
        TextRecognizer reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        reader.process(InputImage.fromBitmap(photo, 0))
            .addOnSuccessListener(text -> call.resolve(new JSObject().put("lines", lines(text))))
            .addOnFailureListener(e -> call.reject("The label reader isn't ready. The first time, Google Play services has to download it, so try again in a minute, or type it in."))
            .addOnCompleteListener(t -> reader.close());
    }

    private static JSArray lines(Text text) {
        JSArray out = new JSArray();
        for (Text.TextBlock b : text.getTextBlocks()) for (Text.Line l : b.getLines()) {
            Rect r = l.getBoundingBox();
            if (r != null) out.put(new JSObject().put("t", l.getText()).put("x", r.left).put("y", r.top).put("w", r.width()).put("h", r.height()));
        }
        return out;
    }

    /** Only these two addresses, and nothing about the family is sent: just the barcode. */
    static boolean allowed(String url) {
        return url.startsWith("https://world.openfoodfacts.org/api/") || url.startsWith("https://api.nal.usda.gov/fdc/");
    }

    static JSObject lookup(String url) throws IOException {
        if (!allowed(url)) throw new IOException("Unknown address");
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        try {
            h.setConnectTimeout(10_000);
            h.setReadTimeout(15_000);
            h.setRequestProperty("User-Agent", "BabyFeedingApp/1.0");
            h.setRequestProperty("Accept", "application/json");
            int code = h.getResponseCode();
            String body = "";
            if (code == 200) try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                for (int n; (n = in.read(buf)) > 0 && out.size() < MOST; ) out.write(buf, 0, n);
                body = out.toString("UTF-8");
            }
            return new JSObject().put("status", code).put("body", body);
        } finally { h.disconnect(); }
    }
}
