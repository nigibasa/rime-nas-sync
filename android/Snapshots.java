// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nigibasa.rimesync;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.*;
import java.util.*;

final class Snapshots {
    static final String TRIME = "com.osfans.trime.naslite";
    static final String ALERTS = "com.osfans.trime.mergealerts";
    static final String STOCK = "com.osfans.trime";
    static final String ROOT = "files/rime/sync";
    private final ContentResolver resolver;
    final Uri tree;
    final String keyboard;

    Snapshots(Context app, Uri folder) throws IOException {
        if (folder == null || !"content".equals(folder.getScheme()) || !DocumentsContract.isTreeUri(folder)
                || !ROOT.equals(DocumentsContract.getTreeDocumentId(folder))) throw new IOException();
        String authority = folder.getAuthority();
        if ((TRIME + ".provider").equals(authority)) keyboard = TRIME;
        else if ((ALERTS + ".provider").equals(authority)) keyboard = ALERTS;
        else if ((STOCK + ".provider").equals(authority)) keyboard = STOCK;
        else throw new IOException();
        resolver = app.getContentResolver();
        tree = folder;
    }

    private Uri doc(String path) {
        return DocumentsContract.buildDocumentUriUsingTree(tree, ROOT + (path.isEmpty() ? "" : "/" + path));
    }

    private boolean exists(Uri uri) throws IOException {
        // A direct lookup of a missing document can return a null Cursor. Enumerate
        // its existing parent to distinguish absence from a lost permission.
        String id = DocumentsContract.getDocumentId(uri);
        String parent = id.substring(0, id.lastIndexOf('/'));
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
        try (Cursor rows = resolver.query(children, new String[]{Document.COLUMN_DOCUMENT_ID},null,null,null)) {
            if (rows == null) throw new IOException();
            while (rows.moveToNext()) if (id.equals(rows.getString(0))) return true;
            return false;
        }
    }

    List<String> candidates() throws Exception {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, ROOT);
        List<String> result = new ArrayList<>();
        try (Cursor rows = resolver.query(children, new String[]{Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (rows == null) throw new IOException();
            while (rows.moveToNext()) {
                String id = rows.getString(0);
                if (id == null || !Transport.IDENT.matcher(id).matches()
                        || !Document.MIME_TYPE_DIR.equals(rows.getString(1))) continue;
                try {
                    if (id.equals(Transport.id(read(doc(id + "/" + Transport.FILE))))) result.add(id);
                } catch (IOException missing) { /* Other dictionaries are not shared. */ }
            }
        }
        return result;
    }

    private byte[] read(Uri uri) throws IOException {
        return Transport.read(resolver.openInputStream(uri), Transport.LIMIT);
    }

    byte[] stable(String owner) throws Exception {
        if (!Transport.IDENT.matcher(owner).matches()) throw new IOException();
        Uri file = doc(owner + "/" + Transport.FILE);
        byte[] data = read(file);
        if (!Transport.id(data).equals(owner)) throw new IOException();
        Thread.sleep(350);
        if (!Arrays.equals(read(file), data)) throw new IOException();
        return data;
    }

    private void rename(Uri from, Uri to, String name) throws Exception {
        if (!to.equals(DocumentsContract.renameDocument(resolver, from, name)) || !exists(to))
            throw new IOException();
    }

    void save(String owner, byte[] data) throws Exception {
        String peer = Transport.id(data);
        if (peer.equalsIgnoreCase(owner)) throw new IOException();
        Uri dir = doc(peer);
        if (!exists(dir)) {
            if (!dir.equals(DocumentsContract.createDocument(resolver, doc(""), Document.MIME_TYPE_DIR, peer)))
                throw new IOException();
        }
        Uri target = doc(peer + "/" + Transport.FILE);
        Uri backup = doc(peer + "/rime-nas.previous");
        if (exists(backup)) {
            if (!peer.equals(Transport.id(read(backup)))) throw new IOException();
            if (!exists(target)) rename(backup,target,Transport.FILE);
        }
        boolean old = exists(target);
        if (old) {
            byte[] before = read(target);
            if (!peer.equals(Transport.id(before))) throw new IOException();
            if (Arrays.equals(before, data)) return;
        }
        String partial = "rime-nas-" + UUID.randomUUID() + ".partial";
        Uri tmp = doc(peer + "/" + partial);
        if (exists(tmp)) throw new IOException();
        if (!tmp.equals(DocumentsContract.createDocument(resolver,dir,"application/octet-stream",partial)))
            throw new IOException();
        try (OutputStream out = resolver.openOutputStream(tmp,"wt")) {
            if (out == null) throw new IOException();
            out.write(data);
        }
        if (!Arrays.equals(data,read(tmp))) throw new IOException();
        if (old) {
            if (exists(backup)) {
                if (!peer.equals(Transport.id(read(backup)))) throw new IOException();
                if (!DocumentsContract.deleteDocument(resolver,backup)) throw new IOException();
            }
            rename(target,backup,"rime-nas.previous");
        }
        try { rename(tmp,target,Transport.FILE); }
        catch (Exception e) {
            if (old && !exists(target) && exists(backup)) rename(backup,target,Transport.FILE);
            throw e;
        }
    }
}
