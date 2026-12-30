package com.hobbyvault.app;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

// The back button is handled in index.html via the @capacitor/app plugin.
// BackupFolderPlugin lets the user pick a folder with Android's folder picker
// and writes the automatic backups into it.
public class MainActivity extends BridgeActivity {

    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(BackupFolderPlugin.class); // must come before super.onCreate
        super.onCreate(savedInstanceState);
    }

    @CapacitorPlugin(name = "BackupFolder")
    public static class BackupFolderPlugin extends Plugin {

        private static final int ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;

        @PluginMethod
        public void choose(PluginCall call) {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            intent.addFlags(ACCESS | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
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
            Uri tree = data.getData();
            try {
                // keeps access after the app is closed
                getContext().getContentResolver().takePersistableUriPermission(tree, ACCESS);
            } catch (SecurityException e) {
                call.reject("That folder does not allow saving. Choose another.");
                return;
            }
            // e.g. "primary:Documents/Vault" -> "Documents/Vault"
            String id = DocumentsContract.getTreeDocumentId(tree);
            String name = id.startsWith("primary:") ? "Phone storage/" + id.substring(8) : id;
            JSObject out = new JSObject();
            out.put("tree", tree.toString());
            out.put("name", name);
            call.resolve(out);
        }

        @PluginMethod
        public void save(PluginCall call) {
            final String tree = call.getString("tree");
            final String name = call.getString("name");
            final String from = call.getString("from");
            final int keep = call.getInt("keep", 3);
            if (tree == null || name == null || from == null) {
                call.reject("Missing details");
                return;
            }
            new Thread(() -> {
                try {
                    write(Uri.parse(tree), name, Uri.parse(from).getPath(), keep);
                    call.resolve();
                } catch (Exception e) {
                    call.reject("Could not save to the backup folder (" + e.getMessage() + "). Choose it again.");
                }
            }).start();
        }

        // Writes under a temporary name, renames when complete, then removes old backups
        private void write(Uri tree, String name, String source, int keep) throws Exception {
            ContentResolver resolver = getContext().getContentResolver();
            Uri dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
            Uri part = DocumentsContract.createDocument(resolver, dir, "application/octet-stream", name + ".part");
            if (part == null) throw new Exception("could not create the file");
            try {
                try (InputStream in = new FileInputStream(source);
                     OutputStream out = resolver.openOutputStream(part, "w")) {
                    if (out == null) throw new Exception("could not open the file");
                    byte[] buffer = new byte[65536];
                    int n;
                    while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
                }
                for (String[] f : list(resolver, tree)) {
                    if (f[0].equals(name)) delete(resolver, tree, f[1]);
                }
                if (DocumentsContract.renameDocument(resolver, part, name) == null) {
                    throw new Exception("could not finish the file");
                }
            } catch (Exception e) {
                try {
                    DocumentsContract.deleteDocument(resolver, part);
                } catch (Exception ignored) {
                }
                throw e;
            }
            List<String> names = new ArrayList<>();
            List<String[]> files = list(resolver, tree);
            for (String[] f : files) {
                if (f[0].startsWith("hobby-vault-auto-") && f[0].endsWith(".json")) names.add(f[0]);
            }
            Collections.sort(names); // the date is in the name, so oldest comes first
            for (int i = 0; i < names.size() - keep; i++) {
                for (String[] f : files) {
                    if (f[0].equals(names.get(i))) delete(resolver, tree, f[1]);
                }
            }
        }

        // Each entry is {file name, document id}
        private List<String[]> list(ContentResolver resolver, Uri tree) {
            List<String[]> files = new ArrayList<>();
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
            String[] columns = {Document.COLUMN_DISPLAY_NAME, Document.COLUMN_DOCUMENT_ID};
            try (Cursor c = resolver.query(children, columns, null, null, null)) {
                while (c != null && c.moveToNext()) files.add(new String[]{c.getString(0), c.getString(1)});
            }
            return files;
        }

        private void delete(ContentResolver resolver, Uri tree, String id) {
            try {
                DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, id));
            } catch (Exception ignored) {
            }
        }
    }
}
