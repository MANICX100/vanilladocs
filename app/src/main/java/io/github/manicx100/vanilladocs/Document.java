package io.github.manicx100.vanilladocs;

import org.json.*;
import java.util.*;

final class Document {
    String id, title, revision;
    final List<Part> parts = new ArrayList<>();
    static final String[] FORMATS = {"bold", "italic", "underline", "strikethrough"};

    static String shareTitle(String text) {
        String line = text.trim().split("[\\r\\n]", 2)[0].trim();
        if (line.isEmpty()) return "Untitled document";
        return line.substring(0, line.offsetByCodePoints(0, Math.min(120, line.codePointCount(0, line.length()))));
    }

    static String clean(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n')
            .replaceAll("[\\x00-\\x08\\x0b-\\x1f\\ue000-\\uf8ff]", "");
    }

    static Document draft(String text) {
        Document d = new Document();
        d.title = text.isEmpty() ? "" : shareTitle(text);
        Part p = new Part("Body", null, null, 1);
        p.text.append(text);
        p.change(0, 0, text);
        d.parts.add(p);
        return d;
    }

    static String name(JSONObject object, String field, String fallback) {
        String value = object.isNull(field) ? "" : object.optString(field);
        return value.trim().isEmpty() ? fallback : value;
    }

    static Document parse(JSONObject json, String driveName) throws JSONException {
        return parse(json,driveName,false);
    }

    static Document parse(JSONObject json, String driveName, boolean images) throws JSONException {
        Document d = new Document();
        d.id = json.getString("documentId");
        d.title = name(json,"title",driveName);
        d.revision = json.optString("revisionId", "");
        JSONArray tabs = json.optJSONArray("tabs");
        if (tabs == null || tabs.length() == 0)
            d.read(json.getJSONObject("body"),"Body",null,null,images ? json : null);
        else d.tabs(tabs, "", images);
        for (Part p : d.parts) {
            int n = p.text.length();
            if (n > 0 && p.text.charAt(n-1) == '\n') p.text.setLength(n-1);
        }
        return d;
    }

    private void tabs(JSONArray tabs, String prefix, boolean images) throws JSONException {
        for (int i = 0; tabs != null && i < tabs.length(); i++) {
            JSONObject tab = tabs.getJSONObject(i), data = tab.getJSONObject("documentTab");
            String name = prefix + name(tab,"title","Tab " + (i+1));
            // An omitted tab ID targets the first tab. Never guess for other tabs.
            String id = prefix.isEmpty() && i == 0 ? tab.optString("tabId",null) : tab.getString("tabId");
            read(data.getJSONObject("body"), name, id, null, images ? data : null);
            for (String type : new String[]{"headers","footers","footnotes"}) {
                JSONObject segments = data.optJSONObject(type);
                if (segments == null) continue;
                Iterator<String> keys = segments.keys();
                for (int n = 1; keys.hasNext(); n++) {
                    String key = keys.next();
                    read(segments.getJSONObject(key), name + " · " + type.substring(0,type.length()-1) + " " + n, id, key, images ? data : null);
                }
            }
            tabs(tab.optJSONArray("childTabs"), name + " / ", images);
        }
    }

    // Keep contiguous text editable. Tables and objects occupy structural indices
    // that must never be included in a text deletion.
    private void read(JSONObject body, String label, String tab, String segment, JSONObject images) throws JSONException {
        JSONArray content = body.optJSONArray("content");
        Part part = null;
        int sequence = 0;
        for (int i = 0; content != null && i < content.length(); i++) {
            JSONObject block = content.getJSONObject(i), paragraph = block.optJSONObject("paragraph");
            if (paragraph == null) {
                part = null;
                JSONObject table = block.optJSONObject("table");
                if (table == null) continue;
                JSONArray rows = table.getJSONArray("tableRows");
                String tableName = label + " · Table " + (++sequence);
                for (int r = 0; r < rows.length(); r++) {
                    JSONArray cells = rows.getJSONObject(r).getJSONArray("tableCells");
                    for (int c = 0; c < cells.length(); c++)
                        read(cells.getJSONObject(c), tableName + " · " + (r+1) + "," + (c+1), tab, segment, images);
                }
                continue;
            }
            if (images != null) {
                JSONArray ids = paragraph.optJSONArray("positionedObjectIds");
                for (int j=0; ids != null && j<ids.length(); j++) {
                    if (picture(images,"positioned",ids.optString(j),label,tab,segment,block.optInt("startIndex")))
                        part = null;
                }
            }
            JSONArray elements = paragraph.getJSONArray("elements");
            for (int e = 0; e < elements.length(); e++) {
                JSONObject element = elements.getJSONObject(e), run = element.optJSONObject("textRun");
                int index = element.optInt("startIndex", 0);
                if (run == null) {
                    JSONObject inline = images == null ? null : element.optJSONObject("inlineObjectElement");
                    if (inline != null) picture(images,"inline",inline.optString("inlineObjectId"),label,tab,segment,index);
                    part = null;
                    continue;
                }
                if (part == null || part.base + part.text.length() != index) {
                    sequence++;
                    part = new Part(sequence == 1 ? label : label + " · " + sequence, tab, segment, index);
                    parts.add(part);
                }
                int start = part.text.length();
                part.text.append(run.getString("content"));
                JSONObject style = run.optJSONObject("textStyle");
                if (style != null) for (int k = 0; k < FORMATS.length; k++)
                    if (style.optBoolean(FORMATS[k])) part.styles.add(new int[]{start,part.text.length(),k});
            }
        }
    }

    private boolean picture(JSONObject data, String kind, String id, String label, String tab, String segment, int index) {
        JSONObject object = data.optJSONObject(kind+"Objects");
        if (object != null) object = object.optJSONObject(id);
        if (object != null) object = object.optJSONObject(kind+"ObjectProperties");
        if (object != null) object = object.optJSONObject("embeddedObject");
        if (object == null) return false;
        JSONObject image = object.optJSONObject("imageProperties");
        if (image == null || image.isNull("contentUri")) return false;
        String caption = name(object,"description",name(object,"title",""));
        Part part = new Part(label+" · Image "+(++pictures)+(caption.isEmpty() ? "" : " · "+caption),tab,segment,index);
        part.image = image.optString("contentUri");
        parts.add(part);
        return true;
    }

    int pictures;

    // Earlier edits move later cells and text in the same segment for future saves.
    void committed() {
        int shift = 0;
        Part previous = null;
        for (Part p : parts) {
            if (previous == null || !Objects.equals(previous.tab,p.tab) ||
                    !Objects.equals(previous.segment,p.segment)) shift = 0;
            p.base += shift;
            for (Edit edit : p.edits)
                if (edit.style < 0) shift += edit.added.length() - edit.removed;
            p.edits.clear();
            previous = p;
        }
    }

    static final class Part {
        final String label, tab, segment;
        int base;
        String image;
        final StringBuilder text = new StringBuilder();
        final List<int[]> styles = new ArrayList<>();
        final List<Edit> edits = new ArrayList<>();

        Part(String label, String tab, String segment, int base) {
            this.label = label;
            this.tab = tab;
            this.segment = segment;
            this.base = base;
        }
        public String toString() { return label; }

        void change(int at, int removed, String added) {
            if (removed == 0 && added.isEmpty()) return;
            if (!edits.isEmpty()) {
                Edit last = edits.get(edits.size()-1);
                int offset = at - last.at;
                if (last.style < 0 && offset >= 0 && offset + removed <= last.added.length()) {
                    last.added.replace(offset, offset + removed, added);
                    if (last.removed == 0 && last.added.length() == 0) edits.remove(edits.size()-1);
                    return;
                }
            }
            edits.add(new Edit(at, removed, added, -1, false));
        }

        void format(int at, int end, int style, boolean on) {
            edits.add(new Edit(at, end-at, "", style, on));
        }

        private JSONObject location() throws JSONException {
            return new JSONObject().put("tabId", tab).put("segmentId", segment);
        }

        void append(JSONArray requests) throws JSONException {
            for (Edit edit : edits) {
                int at = base + edit.at;
                if (edit.removed > 0) {
                    JSONObject range = location().put("startIndex", at).put("endIndex", at + edit.removed);
                    JSONObject args = new JSONObject().put("range", range);
                    if (edit.style >= 0) {
                        String field = FORMATS[edit.style];
                        args.put("textStyle", new JSONObject().put(field, edit.on)).put("fields",field);
                        requests.put(new JSONObject().put("updateTextStyle", args));
                    } else requests.put(new JSONObject().put("deleteContentRange", args));
                }
                if (edit.added.length() > 0) requests.put(new JSONObject().put("insertText",
                    new JSONObject().put("location", location().put("index", at)).put("text", edit.added.toString())));
            }
        }
    }

    record Edit(int at, int removed, StringBuilder added, int style, boolean on) {
        Edit(int at, int removed, String added, int style, boolean on) {
            this(at, removed, new StringBuilder(added), style, on);
        }
    }

    JSONObject batch() throws JSONException {
        JSONArray requests = new JSONArray();
        // Later sections first so earlier edits cannot shift their offsets.
        for (int i = parts.size()-1; i >= 0; i--) parts.get(i).append(requests);
        return new JSONObject().put("requests",requests)
            .put("writeControl", new JSONObject().put("requiredRevisionId", revision));
    }
}
