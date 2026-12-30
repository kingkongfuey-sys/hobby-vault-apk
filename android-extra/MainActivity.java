package com.hobbyvault.app;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;

import androidx.activity.result.ActivityResult;

import com.getcapacitor.BridgeActivity;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;

import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

// The back button is handled in index.html via the @capacitor/app plugin.
// DriveFilePlugin lets the user pick a backup file with Android's "Save to" screen
// (Google Drive appears there) and lets the app overwrite that same file later.
public class MainActivity extends BridgeActivity {

    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(DriveFilePlugin.class); // must come before super.onCreate
        super.onCreate(savedInstanceState);
    }

    @CapacitorPlugin(name = "DriveFile")
    public static class DriveFilePlugin extends Plugin {

        @PluginMethod
        public void choose(PluginCall call) {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_TITLE, call.getString("name", "hobby-vault-backup.json"));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(call, intent, "chosen");
        }

        @ActivityCallback
        private void chosen(PluginCall call, ActivityResult result) {
            if (call == null) return;
            Intent data = result.getData();
            if (result.getResultCode() != Activity.RESULT_OK || data == null || data.getData() == null) {
                call.reject("cancelled");
                return;
            }
            Uri uri = data.getData();
            try {
                // keeps write access after the app is closed
                getContext().getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (SecurityException e) {
                call.reject("That location does not allow automatic saving. Choose another.");
                return;
            }
            String name = "backup file";
            try (Cursor c = getContext().getContentResolver()
                    .query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) name = c.getString(0);
            } catch (Exception ignored) {
            }
            JSObject out = new JSObject();
            out.put("uri", uri.toString());
            out.put("name", name);
            call.resolve(out);
        }

        @PluginMethod
        public void write(PluginCall call) {
            final String uri = call.getString("uri");
            final String from = call.getString("from");
            if (uri == null || from == null) {
                call.reject("Missing file");
                return;
            }
            new Thread(() -> {
                try (InputStream in = new FileInputStream(Uri.parse(from).getPath());
                     OutputStream out = getContext().getContentResolver().openOutputStream(Uri.parse(uri), "wt")) {
                    if (out == null) throw new Exception("Could not open the file");
                    byte[] buffer = new byte[65536];
                    int n;
                    while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
                } catch (Exception e) {
                    call.reject(e.getMessage());
                    return;
                }
                call.resolve();
            }).start();
        }
    }
}
