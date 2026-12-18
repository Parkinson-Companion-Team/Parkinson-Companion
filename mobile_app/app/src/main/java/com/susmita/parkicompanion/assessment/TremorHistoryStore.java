package com.susmita.parkicompanion.assessment;

import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public final class TremorHistoryStore {

    private static final String FILE_NAME = "tremor_summaries.json";
    private static final int MAX_ENTRIES = 20;

    private TremorHistoryStore() {}

    public static List<Entry> load(Context context) throws IOException, JSONException {
        AtomicFile file = getFile(context);
        if (!file.getBaseFile().exists()) {
            return new ArrayList<>();
        }

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (FileInputStream input = file.openRead()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
        }

        JSONArray jsonEntries = new JSONArray(output.toString(StandardCharsets.UTF_8.name()));
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < jsonEntries.length(); i++) {
            JSONObject item = jsonEntries.getJSONObject(i);
            entries.add(new Entry(item.getLong("savedAt"), item.getString("summary")));
        }
        return entries;
    }

    public static void save(Context context, String summary) throws IOException, JSONException {
        List<Entry> entries = load(context);
        entries.add(0, new Entry(System.currentTimeMillis(), summary));
        if (entries.size() > MAX_ENTRIES) {
            entries = new ArrayList<>(entries.subList(0, MAX_ENTRIES));
        }

        JSONArray jsonEntries = new JSONArray();
        for (Entry entry : entries) {
            JSONObject item = new JSONObject();
            item.put("savedAt", entry.savedAt);
            item.put("summary", entry.summary);
            jsonEntries.put(item);
        }

        AtomicFile file = getFile(context);
        FileOutputStream output = file.startWrite();
        try {
            output.write(jsonEntries.toString().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(output);
        } catch (IOException error) {
            file.failWrite(output);
            throw error;
        }
    }

    public static void clear(Context context) {
        getFile(context).delete();
    }

    private static AtomicFile getFile(Context context) {
        return new AtomicFile(new File(context.getNoBackupFilesDir(), FILE_NAME));
    }

    public static final class Entry {
        public final long savedAt;
        public final String summary;

        Entry(long savedAt, String summary) {
            this.savedAt = savedAt;
            this.summary = summary;
        }
    }
}
