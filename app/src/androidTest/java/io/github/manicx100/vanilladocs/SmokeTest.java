package io.github.manicx100.vanilladocs;

import android.app.*;
import android.content.*;
import android.graphics.pdf.PdfDocument;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;

/** Runs on a fresh debug install with no Google account, GMS or network. */
public final class SmokeTest extends Instrumentation {
    private MainActivity activity;
    private volatile int saves;
    private volatile int trashed;
    private final String sample = "Reading list\nFirst item 🙂";

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    private final class Fake extends Cloud {
        Fake() { super(activity); }
        @Override boolean connected() { return true; }
        @Override JSONObject list(String query, String page) throws Exception {
            return new JSONObject("{files:[{id:'doc',name:'Reading list',modifiedTime:'2026-01-01',capabilities:{canTrash:true}},{id:'other',name:'Shared',capabilities:{canTrash:false}}]}");
        }
        @Override void trash(String id) {
            if (!"doc".equals(id)) throw new AssertionError("Wrong document");
            trashed++;
        }
        @Override Document open(String id, String name) throws Exception {
            return Document.parse(new JSONObject("""
                {"revisionId":"v2","documentId":"doc","tabs":[
                {"tabId":"t.0","documentTab":{"body":{"content":[
                {"paragraph":{"elements":[{"startIndex":1,"textRun":{"content":"First item\\n"}}]}}]}}}]}
                """),name);
        }
        @Override void save(Document d, String title) throws Exception {
            Cloud.save(d,title,(url,method,params) -> {
                if (url.endsWith("/documents")) {
                    if (saves!=0 || !title.equals("Reading list")) throw new Exception("Incorrect title");
                    return new JSONObject("{documentId:'doc',revisionId:'v1'}");
                }
                JSONObject insert = params.getJSONArray("requests").getJSONObject(0).getJSONObject("insertText");
                if (!insert.getString("text").equals(saves==0 ? sample : "!")) throw new Exception("Incorrect body");
                if (saves==1 && insert.getJSONObject("location").getInt("index")!=11) throw new Exception("Bad offset");
                saves++;
                return new JSONObject("{writeControl:{requiredRevisionId:'v2'}}");
            });
        }
        @Override void export(String id, OutputStream out) throws Exception {
            PdfDocument pdf = new PdfDocument();
            try {
                pdf.finishPage(pdf.startPage(new PdfDocument.PageInfo.Builder(360,480,1).create()));
                pdf.writeTo(out);
            } finally {
                pdf.close();
            }
        }
    }

    private Object field(String key) {
        try {
            Field f = MainActivity.class.getDeclaredField(key);
            f.setAccessible(true);
            return f.get(activity);
        } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
    }

    private void action(Runnable click) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        runOnMainSync(() -> {
            try { click.run(); } catch (Throwable e) { failure.set(e); }
        });
        if (failure.get()!=null) throw new AssertionError(failure.get());
        for (int i=0;i<100;i++) {
            waitForIdleSync();
            if (Boolean.FALSE.equals(field("busy"))) return;
            SystemClock.sleep(30);
        }
        throw new AssertionError("Timed out");
    }

    private void tap(String label) {
        View content = activity.getWindow().getDecorView();
        java.util.ArrayList<View> matches = new java.util.ArrayList<>();
        content.findViewsWithText(matches,label,View.FIND_VIEWS_WITH_TEXT);
        for (View v:matches) if (v instanceof Button && v.performClick()) return;
        throw new AssertionError("Button missing: "+label);
    }

    private ListView library() {
        LinearLayout screen = (LinearLayout)field("screen");
        for (int i=0;i<screen.getChildCount();i++)
            if (screen.getChildAt(i) instanceof ListView list) return list;
        throw new AssertionError("Library missing");
    }

    private void chooseTrash(boolean confirm) {
        action(() -> {
            ViewGroup row = (ViewGroup)library().getChildAt(0);
            row.getChildAt(2).performClick();
        });
        action(() -> {
            int which = confirm ? android.R.id.button1 : android.R.id.button2;
            for (View root : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                View button = root.findViewById(which);
                if (button != null && button.performClick()) return;
            }
            throw new AssertionError("Missing confirmation");
        });
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        try {
            activity = (MainActivity)startActivitySync(new Intent(getTargetContext(),MainActivity.class)
                .setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Field cloud = MainActivity.class.getDeclaredField("cloud");
            cloud.setAccessible(true);
            Fake fake = new Fake();
            fake.store("test",sample);
            if (!sample.equals(fake.read("test"))) throw new AssertionError("Keystore");
            cloud.set(activity,fake);
            action(() -> callActivityOnNewIntent(activity,new Intent(Intent.ACTION_PROCESS_TEXT)
                .putExtra(Intent.EXTRA_PROCESS_TEXT,sample).setType("text/plain")));
            if (saves!=1) throw new AssertionError("Automatic save");
            action(() -> tap("Back"));
            action(() -> {
                ListView list = library();
                list.performItemClick(list.getChildAt(0),0,0);
            });
            action(() -> {
                Editor editor = (Editor)field("editor");
                if (!"Reading list".contentEquals(((EditText)field("title")).getText())) throw new AssertionError("Missing Drive name");
                editor.append("!");
                editor.setSelection(0,5);
                editor.toggle(0);
                tap("Save");
            });
            if (saves!=2) throw new AssertionError("Manual save");
            action(() -> tap("Layout"));
            action(() -> ((Dialog)field("preview")).dismiss());
            action(() -> tap("Back"));
            chooseTrash(false);
            if (trashed!=0) throw new AssertionError("Cancelled trash");
            chooseTrash(true);
            if (trashed!=1) throw new AssertionError("Trash count");
            action(() -> {
                ListView list = library();
                if (list.getCount()!=1 || ((ViewGroup)list.getChildAt(0)).getChildAt(2).isShown())
                    throw new AssertionError("Shared document or permissions");
            });
            action(activity::finish);
            report.putString("stream","Smoke test passed\n");
            finish(Activity.RESULT_OK,report);
        } catch (Throwable e) {
            report.putString("stream",android.util.Log.getStackTraceString(e));
            finish(Activity.RESULT_CANCELED,report);
        }
    }
}
