package io.github.manicx100.vanilladocs;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.graphics.pdf.PdfRenderer;
import java.io.*;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.text.style.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;

import org.json.*;

public final class MainActivity extends Activity {
    static final int INK=0xff173b34, MUTED=0xff536760, GREEN=0xff116456, MINT=0xffdfefe7,
        PAPER=0xfffaf8f1, WHITE=Color.WHITE, GOLD=0xfff8e7b3;
    static final int FULL=-1, AUTO=-2;
    private Cloud cloud;
    private FrameLayout root;
    private LinearLayout screen;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService lists = Executors.newSingleThreadExecutor();
    private Future<?> refresh;
    private int generation;
    private long updated;
    private boolean reported;
    private BaseAdapter adapter;
    private TextView listLabel, empty;
    private ListView list;
    private List<JSONObject> recent;
    private boolean busy, dirty;
    private Document doc;
    private String query="", page="";
    private final List<JSONObject> files = new ArrayList<>();

    private TextView status;
    private EditText title;
    private Editor editor;
    private Spinner sections;
    private FindBar find;
    private Button layout;
    private AlertDialog progress;
    private Dialog preview;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        cloud = new Cloud(this);
        root = new FrameLayout(this);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v,w) -> {
                Insets in = w.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
                v.setPadding(in.left,in.top,in.right,in.bottom);
                return w;
            });
        }
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,this::back);
        if (saved != null || (getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0 || !receive(getIntent())) home();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        receive(intent);
    }

    @Override protected void onRestart() {
        super.onRestart();
        if (list != null && refresh == null && !busy && needsRefresh()) fetch(false);
    }

    @Override protected void onDestroy() {
        stopRefresh();
        lists.shutdownNow();
        if (find != null) find.close();
        if (progress != null) progress.dismiss();
        if (preview != null) preview.dismiss();
        io.shutdown();
        super.onDestroy();
    }

    private boolean receive(Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_MAIN.equals(action)) return false;
        if (busy) { toast("Please wait for this operation, then try again."); return true; }
        if (Intent.ACTION_VIEW.equals(action) && intent.getData()!=null && !cloud.connected()) {
            if (screen == null) welcome();
            run("Signing in…", () -> {
                cloud.authorize(intent.getData());
                return cloud.read("share");
            }, text -> {
                if (text.isEmpty()) home();
                else createShared(text);
            });
            return true;
        }
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_PROCESS_TEXT.equals(action)) return false;
        CharSequence extra = intent.getCharSequenceExtra(Intent.ACTION_SEND.equals(action)
            ? Intent.EXTRA_TEXT : Intent.EXTRA_PROCESS_TEXT);
        String text = extra == null ? "" : Document.clean(extra.toString());
        if (text.trim().isEmpty()) { toast("No text to save"); return false; }
        Runnable send = () -> {
            if (cloud.connected()) createShared(text);
            else run("Keeping your selection…", () -> { cloud.store("share",text); return text; }, ignored -> welcome());
        };
        if (dirty) discard(send);
        else send.run();
        return true;
    }

    private void createShared(String text) {
        restoreRecent();
        doc = Document.draft(text);
        edit(false);
        changed();
        save();
    }

    private void home() {
        doc = null;
        dirty = false;

        editor = null;
        title = null;
        sections = null;
        status = null;
        layout = null;
        if (cloud.connected()) {
            library();
            if (recent == null) empty.setText("Loading documents…");
            else if (needsRefresh()) fetch(false);
        } else welcome();
    }

    private boolean needsRefresh() {
        return updated == 0 || SystemClock.elapsedRealtime()-updated > 60000;
    }

    private void restoreRecent() {
        if (recent != null) return;
        String session = cloud.session();
        int request = generation;
        io.execute(() -> {
            List<JSONObject> cached = rows(cloud.recent());
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || recent != null || !session.equals(cloud.session())) return;
                recent = cached;
                if (query.isEmpty() && files.isEmpty() && !cached.isEmpty()) {
                    files.addAll(cached);
                    if (list != null) {
                        listLabel.setText("Saved list");
                        showRows();
                    }
                }
                if (request != generation || list == null) return;
                // On a cache hit, let Android lay out the rows before starting auth and TLS.
                if (cached.isEmpty()) fetch(false);
                else list.post(() -> { if (request == generation) fetch(false); });
            });
        });
    }

    private static List<JSONObject> rows(JSONArray items) {
        List<JSONObject> rows = new ArrayList<>(items.length());
        for (int i=0; i<items.length(); i++) {
            JSONObject file = items.optJSONObject(i);
            if (file != null && !file.optString("id").isEmpty()) rows.add(file);
        }
        return rows;
    }

    private static boolean samePage(List<JSONObject> old, List<JSONObject> fresh) {
        if (old == null || old.size() != fresh.size()) return false;
        for (int i=0;i<old.size();i++) {
            JSONObject a = old.get(i), b = fresh.get(i);
            if (!a.optString("id").equals(b.optString("id")) ||
                !a.optString("name").equals(b.optString("name")) ||
                !a.optString("modifiedTime").equals(b.optString("modifiedTime")) ||
                canTrash(a) != canTrash(b)) return false;
        }
        return true;
    }

    private static boolean canTrash(JSONObject file) {
        JSONObject permissions = file.optJSONObject("capabilities");
        return permissions != null && permissions.optBoolean("canTrash");
    }

    private void remember() {
        String session = cloud.session();
        JSONArray snapshot = new JSONArray(recent);
        io.execute(() -> cloud.remember(snapshot,session));
    }

    private void showRows() {
        adapter.notifyDataSetChanged();
        if (!reported && !files.isEmpty()) {
            reported = true;
            list.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                final ListView view = list;
                public boolean onPreDraw() {
                    view.getViewTreeObserver().removeOnPreDrawListener(this);
                    reportFullyDrawn();
                    return true;
                }
            });
        }
    }

    private interface Consumer<T> { void accept(T result); }

    private <T> void run(String label, Callable<T> task, Consumer<T> done) {
        if (busy) return;
        busy = true;
        progress = new AlertDialog.Builder(this).setView(line(new ProgressBar(this),text(label,16,INK))).setCancelable(false).create();
        progress.show();
        io.execute(() -> {
            try {
                T result = task.call();
                runOnUiThread(() -> { if (ready()) done.accept(result); });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!ready()) return;
                    if (screen == null) welcome();
                    String msg = e.getMessage();
                    if (e instanceof java.net.UnknownHostException) msg = "Check your internet connection and try again.";
                    new AlertDialog.Builder(this).setTitle("Couldn’t finish").setMessage(msg == null ?
                        "Please try again." : msg).setPositiveButton("OK",null).show();
                });
            }
        });
    }

    private boolean ready() {
        busy = false;
        if (isDestroyed() || isFinishing()) return false;
        progress.dismiss();
        return true;
    }

    private void welcome() {
        reset();
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = column();
        scroll.addView(content);
        screen.addView(scroll,FULL,FULL);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.icon);
        content.addView(icon, dp(68), dp(68));
        gap(content,22);
        content.addView(heading("Vanilla Docs",38));
        content.addView(text("Read, edit and save Google Docs without Google Play Services.",18,MUTED));
        gap(content,24);
        if (cloud.pending()) {
            TextView notice = text("Selection ready  ·  Sign in to create your document automatically.",16,INK);
            box(notice,GOLD,16);
            content.addView(notice);
            content.addView(button("Discard selection",PAPER,() -> {cloud.clearShare(); welcome();}));
        }
        LinearLayout card = column();
        box(card,WHITE,18);
        card.addView(strong("Connect Google Drive",20));
        card.addView(text("Connect once to browse your documents and turn highlighted text into a new document from Android’s Share menu.",16,MUTED));
        gap(card,16);
        card.addView(button("Set up sign-in  →",GREEN,this::configure),FULL,dp(52));
        card.addView(button("How to set up sign-in",WHITE,() ->
            browse(Uri.parse("https://github.com/MANICX100/vanilladocs#sign-in"))),FULL,dp(48));
        content.addView(card);
        gap(content,12);
        content.addView(button("Try the editor",MINT,() -> {
            doc = Document.draft("Select some words to try the formatting tools.\n\nYou can share your writing with other apps using the Share button.");
            doc.title = "Try Vanilla Docs";
            edit(true);
        }),FULL,dp(50));
    }

    private void configure() {
        EditText config = field("Android client ID or HTTPS server",16);
        config.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        config.setText(cloud.configuration());
        LinearLayout form = column();
        form.setPadding(dp(20),dp(8),dp(20),0);
        form.addView(config,FULL,dp(56));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Sign in with Google")
            .setMessage("Use your own OAuth client or a server you control. Sign-in opens in your browser. The app requests full Drive access to list, edit and rename documents. A sign-in server can see your tokens.")
            .setView(form).setPositiveButton("Continue",null).setNegativeButton("Cancel",null).show();
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = config.getText().toString().trim();
            if (value.isEmpty()) { config.setError("Enter your client ID or server"); return; }
            dialog.dismiss();
            run("Preparing sign-in…",() -> cloud.login(value),this::browse);
        });
    }

    private void library() {
        reset();
        restoreRecent();
        screen.addView(line(heading("Documents",30),button("Account",MINT,this::account)));
        gap(screen,12);
        LinearLayout search = line();
        screen.addView(search,FULL,dp(48));
        if (query.isEmpty()) {
            TextView prompt = text("Search by title",17,MUTED);
            box(prompt,WHITE,0);
            prompt.setPadding(dp(14),0,dp(14),0);
            prompt.setGravity(Gravity.CENTER_VERTICAL);
            prompt.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.find,0,0,0);
            prompt.setCompoundDrawablePadding(dp(12));
            prompt.setFocusable(true);
            prompt.setOnClickListener(v -> searchField(search,true));
            search.addView(prompt,FULL,FULL);
        } else searchField(search,false);
        gap(screen,10);
        listLabel = text(query.isEmpty() ? "Recently edited" : "Search results",15,MUTED);
        screen.addView(line(listLabel,
            button("Refresh",PAPER,() -> fetch(false))));
        list = new ListView(this);
        list.setDivider(new ColorDrawable(PAPER));
        list.setDividerHeight(dp(6));
        adapter = new BaseAdapter() {
            public int getCount() { return files.size() + (page.isEmpty()?0:1); }
            public Object getItem(int i) { return i < files.size() ? files.get(i) : null; }
            public long getItemId(int i) { return i; }
            public View getView(int i,View reuse,ViewGroup parent) {
                if (i == files.size()) return text("Load more…",17,GREEN);
                LinearLayout row = reuse instanceof LinearLayout ? (LinearLayout)reuse : null;
                if (row == null) {
                    TextView name = strong("",17);
                    name.setMaxLines(2);
                    name.setEllipsize(TextUtils.TruncateAt.END);
                    TextView date = text("",13,MUTED);
                    row = line(name,date);
                    box(row,WHITE,0);
                    row.setPadding(dp(12),dp(4),dp(4),dp(4));
                    ImageButton trash = new ImageButton(MainActivity.this);
                    trash.setImageResource(R.drawable.trash);
                    trash.setFocusable(false);
                    trash.setOnClickListener(v -> confirmTrash((JSONObject)v.getTag()));
                    row.addView(trash,dp(48),dp(48));
                }
                JSONObject file = files.get(i);
                String name = fileName(file);
                ((TextView)row.getChildAt(0)).setText(name);
                String date = file.optString("modifiedTime");
                ((TextView)row.getChildAt(1)).setText(date.substring(0,Math.min(10,date.length())));
                View trash = row.getChildAt(2);
                trash.setVisibility(canTrash(file) ? View.VISIBLE : View.GONE);
                trash.setTag(file);
                trash.setContentDescription("Delete " + name);
                return row;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((p,v,i,id) -> {
            if (i == files.size()) fetch(true);
            else open(files.get(i));
        });
        screen.addView(list,weight());
        empty = text("No documents here yet",17,MUTED);
        screen.addView(empty,weight());
        list.setEmptyView(empty);
        gap(screen,12);
        screen.addView(button("＋  New document",GREEN,() -> { doc = Document.draft(""); edit(false); }),FULL,dp(54));
    }

    private void searchField(LinearLayout row,boolean focus) {
        row.removeAllViews();
        EditText input = field("Search by title",17);
        input.setText(query);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setOnEditorActionListener((v,a,e) -> {
            if (e == null || e.getAction() == KeyEvent.ACTION_DOWN) search(input);
            return true;
        });
        row.addView(input,new LinearLayout.LayoutParams(0,FULL,1));
        row.addView(button("Search",WHITE,() -> search(input)));
        if (focus) {
            input.requestFocus();
            ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(input,0);
        }
    }

    private void search(EditText field) {
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(field.getWindowToken(),0);
        String term = field.getText().toString().trim();
        if (!term.equals(query)) {
            query = term;
            updated = 0;
            page = "";
            files.clear();
            if (term.isEmpty() && recent != null) files.addAll(recent);
            showRows();
            list.setSelection(0);
        }
        fetch(false);
    }

    private void stopRefresh() {
        generation++;
        if (refresh != null) refresh.cancel(true);
        refresh = null;
    }

    private void fetch(boolean more) {
        stopRefresh();
        int request = generation;
        String term = query, token = more ? page : "";
        listLabel.setText(more ? "Loading more…" : files.isEmpty() ? "Updating…" : "Saved list · Updating…");
        empty.setText("Loading documents…");
        refresh = lists.submit(() -> {
            try {
                JSONObject result = cloud.list(term,token);
                List<JSONObject> fresh = rows(result.getJSONArray("files"));
                runOnUiThread(() -> {
                    if (request != generation) return;
                    refresh = null;
                    boolean unchanged = !more && samePage(files,fresh);
                    if (!more && term.isEmpty() && !samePage(recent,fresh)) {
                        recent = fresh;
                        remember();
                    }
                    if (!unchanged) {
                        if (!more) files.clear();
                        files.addAll(fresh);
                    }
                    updated = SystemClock.elapsedRealtime();
                    boolean wasLastPage = page.isEmpty();
                    page = result.optString("nextPageToken","");
                    listLabel.setText(term.isEmpty() ? "Recently edited" : "Search results");
                    empty.setText(term.isEmpty() ? "No documents here yet" : "No matching documents");
                    if (!unchanged || wasLastPage != page.isEmpty()) showRows();
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (request != generation) return;
                    refresh = null;
                    updated = 0;
                    listLabel.setText(files.isEmpty() ? "Couldn’t load documents" : "Saved list · Update failed");
                    String reason = error.getClass() == IOException.class
                        ? error.getMessage() : "Check your connection and tap Refresh.";
                    empty.setText(reason);
                    if (!files.isEmpty()) toast(reason);
                });
            }
        });
    }

    private void account() {
        new AlertDialog.Builder(this).setTitle("Google Drive").setMessage("Disconnect to remove sign-in data from this phone. You can revoke access in your Google account.")
            .setPositiveButton("Disconnect",(d,w) -> {
                stopRefresh();
                cloud.disconnect();
                recent = null;
                files.clear();
                updated = 0;
                query=page="";
                home();
            })
            .setNegativeButton("Cancel",null).show();
    }

    private static String fileName(JSONObject file) {
        return Document.name(file,"name","Untitled document");
    }

    private void open(JSONObject file) {
        run("Opening…",() -> cloud.open(file.getString("id"),fileName(file)),value -> {doc=value; edit(false);});
    }

    private static boolean remove(List<JSONObject> rows,String id) {
        for (int i=0;i<rows.size();i++) {
            if (id.equals(rows.get(i).optString("id"))) {
                rows.remove(i);
                return true;
            }
        }
        return false;
    }

    private void confirmTrash(JSONObject file) {
        if (busy) return;
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Move document to trash?")
            .setMessage("“" + fileName(file) + "” will move to Google Drive’s trash. You can restore it from Drive.")
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Move to trash",(d,w) -> {
                stopRefresh();
                listLabel.setText(query.isEmpty() ? "Recently edited" : "Search results");
                run("Moving to trash…",() -> {
                    cloud.trash(file.getString("id"));
                    return file.getString("id");
                },id -> {
                    remove(files,id);
                    if (recent != null && remove(recent,id)) remember();
                    adapter.notifyDataSetChanged();
                    toast("Moved to Drive trash");
                });
            }).show();
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setTextColor(0xff99382a);
    }

    private void edit(boolean demo) {
        reset();
        dirty = false;
        editor = null;
        boolean writable = doc.id == null || !doc.revision.isEmpty();
        status = text(demo ? "Preview · unsaved" : writable ? "Google Drive" : "View only",13,MUTED);
        LinearLayout bar = line(button("‹  Back",PAPER,this::back),status,button("Share",MINT,this::share));
        layout = button("Layout",PAPER,this::layout);
        layout.setEnabled(!demo);
        layout.setVisibility(doc.id == null ? View.GONE : View.VISIBLE);
        bar.addView(layout,2);
        screen.addView(bar);
        title = field("Untitled document",24);
        title.setTypeface(Typeface.SERIF,Typeface.BOLD);
        title.setText(doc.title);
        title.setEnabled(writable);
        title.addTextChangedListener(new TextWatcher() {
            public void onTextChanged(CharSequence s,int a,int b,int c) { changed(); }
            public void beforeTextChanged(CharSequence s,int a,int b,int c) {}
            public void afterTextChanged(Editable s) {}
        });
        sections = null;
        if (doc.parts.isEmpty()) {
            screen.addView(title,FULL,dp(60));
            screen.addView(text("No editable text in this document.",16,MUTED));
            screen.addView(button("Open in browser",MINT,this::web));
            return;
        }
        ImageButton search = new ImageButton(this);
        search.setImageResource(R.drawable.find);
        search.setContentDescription("Find in document");
        search.setBackgroundResource(android.R.drawable.list_selector_background);
        search.setOnClickListener(v -> startFind());
        LinearLayout titleRow = line(title);
        titleRow.addView(search,dp(48),dp(48));
        screen.addView(titleRow,FULL,dp(60));
        editor = new Editor(this,this::changed);
        editor.setTextSize(18);
        editor.setTextColor(INK);
        editor.setHintTextColor(MUTED);
        if (!writable) {
            editor.setKeyListener(null);
            editor.setTextIsSelectable(true);
        }
        box(editor,WHITE,16);
        editor.show(doc.parts.get(0));
        if (doc.parts.size()>1) {
            sections = new Spinner(this);
            ArrayAdapter<Document.Part> adapter = new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,doc.parts);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            sections.setAdapter(adapter);
            Editor current = editor;
            Document loaded = doc;
            sections.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                public void onNothingSelected(AdapterView<?> p) {}
                public void onItemSelected(AdapterView<?> p, View v,int i,long id) {

                    if (find == null) current.show(loaded.parts.get(i));
                }
            });
            screen.addView(sections,FULL,dp(48));
        }
        gap(screen,8);
        screen.addView(editor,weight());
        gap(screen,8);
        if (writable) {
            LinearLayout tools = line();
            for (int i=0; i<4; i++) {
                final int kind = i;
                Button b = button("",PAPER,() -> editor.toggle(kind));
                SpannableString label = new SpannableString("BIUS".substring(i,i+1));
                label.setSpan(switch (i) {
                    case 0 -> new StyleSpan(Typeface.BOLD);
                    case 1 -> new StyleSpan(Typeface.ITALIC);
                    case 2 -> new UnderlineSpan();
                    default -> new StrikethroughSpan();
                },0,1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setText(label);
                b.setTextSize(19);
                b.setContentDescription(Document.FORMATS[i]);
                tools.addView(b,new LinearLayout.LayoutParams(0,dp(48),1));
            }
            tools.addView(button(demo ? "Done" : "Save",GREEN,demo ? this::back : this::save),dp(88),dp(48));
            screen.addView(tools);
        } else screen.addView(button("Open in browser",MINT,this::web));
    }

    @Override public boolean onKeyShortcut(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_F && event.isCtrlPressed() && editor != null) {
            startFind();
            return true;
        }
        return super.onKeyShortcut(keyCode,event);
    }

    private void startFind() {
        if (busy || editor == null) return;
        if (find == null) {
            find = new FindBar();
            find.open();
        }
        find.input.requestFocus();
        find.input.selectAll();
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(find.input,0);
    }

    private final class FindBar {
        final EditText input = field("Find in document",16);
        final TextView counter = text("",14,MUTED);
        final Button previous = control("↑","Previous match",() -> move(-1));
        final Button next = control("↓","Next match",() -> move(1));
        final LinearLayout row = line(input);
        final View toolbar = screen.getChildAt(0), titleRow = screen.getChildAt(1);
        final View bottom = screen.getChildAt(screen.getChildCount()-1);
        final BackgroundColorSpan highlight = new BackgroundColorSpan(0xffffd064);
        final String[] snapshot = editor.snapshot(doc);
        Future<?> pending;
        Matches matches;
        int generation;

        Button control(String label,String description,Runnable action) {
            Button b = button(label,PAPER,action);
            b.setTextSize(22);
            b.setPadding(0,0,0,0);
            b.setContentDescription(description);
            return b;
        }

        void open() {
            input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            input.setOnEditorActionListener((v,action,event) -> {
                if (event == null || event.getAction() == KeyEvent.ACTION_DOWN) move(1);
                return true;
            });
            input.addTextChangedListener(new TextWatcher() {
                public void onTextChanged(CharSequence text,int start,int before,int count) { search(text.toString()); }
                public void beforeTextChanged(CharSequence text,int start,int count,int after) {}
                public void afterTextChanged(Editable text) {}
            });
            counter.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            row.addView(counter);
            for (Button b : new Button[]{previous,next,control("×","Close find",this::close)})
                row.addView(b,dp(48),dp(48));
            previous.setEnabled(false);
            next.setEnabled(false);
            toolbar.setVisibility(View.GONE);
            titleRow.setVisibility(View.GONE);
            bottom.setVisibility(View.GONE);
            if (sections != null) sections.setEnabled(false);
            screen.addView(row,0,new LinearLayout.LayoutParams(FULL,dp(52)));
            editor.setOnFocusChangeListener((v,focused) -> { if (focused) close(); });
        }

        void search(String term) {
            if (pending != null) pending.cancel(true);
            int version = ++generation;
            editor.getText().removeSpan(highlight);
            matches = null;
            previous.setEnabled(false);
            next.setEnabled(false);
            counter.setText(term.isEmpty() ? "" : "…");
            if (term.isEmpty()) return;
            pending = io.submit(() -> {
                Matches result = new Matches(snapshot,term);
                runOnUiThread(() -> {
                    if (find != this || generation != version) return;
                    matches = result;
                    previous.setEnabled(result.count()>1);
                    next.setEnabled(result.count()>1);
                    if (result.count() == 0) counter.setText("No matches");
                    else move(0);
                });
            });
        }

        void move(int step) {
            if (matches == null || matches.count()==0) return;
            matches.move(step);
            counter.setText(matches.number()+" / "+matches.count());
            editor.getText().removeSpan(highlight);
            if (sections != null) sections.setSelection(matches.section());
            editor.show(doc.parts.get(matches.section()));
            editor.getText().setSpan(highlight,matches.start(),matches.end(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            editor.setSelection(matches.start());
            editor.post(() -> {
                if (find == this && matches != null && matches.count()>0)
                    editor.bringPointIntoView(matches.start());
            });
        }

        void close() {
            find = null;
            if (pending != null) pending.cancel(true);
            editor.getText().removeSpan(highlight);
            editor.setOnFocusChangeListener(null);
            if (sections != null) sections.setEnabled(true);
            if (input.hasFocus()) ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(input.getWindowToken(),0);
            screen.removeView(row);
            toolbar.setVisibility(View.VISIBLE);
            titleRow.setVisibility(View.VISIBLE);
            bottom.setVisibility(View.VISIBLE);
        }
    }

    private void changed() {
        if (!dirty) status.setText("Unsaved");
        dirty = true;
    }

    private void save() {
        String name = title.getText().toString().trim();
        final String value = name.isEmpty() ? "Untitled document" : name;
        boolean created = doc.id == null;
        run("Saving to Drive…",() -> {
            cloud.save(doc,value);
            cloud.clearShare();
            java.text.SimpleDateFormat date = new java.text.SimpleDateFormat("yyyy-MM-dd",Locale.ROOT);
            date.setTimeZone(TimeZone.getTimeZone("UTC"));
            JSONObject permissions = created ? new JSONObject().put("canTrash",true) : null;
            for (JSONObject previous : files) {
                if (doc.id.equals(previous.optString("id"))) {
                    permissions = previous.optJSONObject("capabilities");
                    break;
                }
            }
            return new JSONObject().put("id",doc.id).put("name",value).put("modifiedTime",date.format(new Date()))
                .put("capabilities",permissions);
        },file -> {
            if (recent == null) recent = new ArrayList<>();
            remove(recent,doc.id);
            recent.add(0,file);
            if (recent.size()>50) recent.remove(50);
            remember();
            remove(files,doc.id);
            if (query.isEmpty() || value.regionMatches(true,0,query,0,query.length())) files.add(0,file);
            updated = 0;
            layout.setVisibility(View.VISIBLE);
            title.setText(value);
            dirty = false;
            status.setText("Saved");
            toast("Saved to Google Drive");
        });
    }

    private void layout() {
        if (dirty) { toast("Save changes first to see the latest layout."); return; }
        File file = new File(getCacheDir(),"layout.pdf");
        run("Loading layout…",() -> {
            try (FileOutputStream out = new FileOutputStream(file)) {
                cloud.export(doc.id,out);
            } catch (Exception error) {
                file.delete();
                throw error;
            }
            return file;
        }, pdf -> {
            preview = new Dialog(this,android.R.style.Theme_Material_Light_NoActionBar);
            LinearLayout panel = column();
            ImageView image = new ImageView(this);
            panel.addView(image,weight());
            TextView number = text("",15,INK);
            class Pages {
                int current, total;
                void go(int page) {
                    if (page < 0 || (total != 0 && page >= total)) return;
                    int width = Math.min(1600,root.getWidth());
                    run("Rendering…",() -> {
                        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(pdf,ParcelFileDescriptor.MODE_READ_ONLY);
                             PdfRenderer renderer = new PdfRenderer(fd);
                             PdfRenderer.Page p = renderer.openPage(page)) {
                            total = renderer.getPageCount();
                            float scale = Math.min((float)width/p.getWidth(),2400f/p.getHeight());
                            Bitmap bitmap = Bitmap.createBitmap(Math.max(1,(int)(scale*p.getWidth())),
                                Math.max(1,(int)(scale*p.getHeight())),Bitmap.Config.ARGB_8888);
                            bitmap.eraseColor(WHITE);
                            p.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                            return bitmap;
                        }
                    }, bitmap -> {
                        current = page;
                        image.setImageBitmap(bitmap);
                        number.setText((page+1)+" / "+total);
                    });
                }
            }
            Pages pages = new Pages();
            panel.addView(line(button("Previous",PAPER,() -> pages.go(pages.current-1)),number,
                button("Next",PAPER,() -> pages.go(pages.current+1)),button("Close",MINT,preview::dismiss)));
            preview.setContentView(panel);
            preview.setOnDismissListener(dialog -> {
                image.setImageDrawable(null);
                pdf.delete();
                preview = null;
            });
            panel.setFitsSystemWindows(true);
            preview.show();
            pages.go(0);
        });
    }

    private void web() { browse(Uri.parse("https://docs.google.com/document/d/"+doc.id+"/edit")); }
    private void share() {
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT,title.getText().toString());
        send.putExtra(Intent.EXTRA_TEXT,editor == null ? title.getText().toString() : editor.getText().toString());
        startActivity(Intent.createChooser(send,"Share current section"));
    }

    private void browse(Uri url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW,url)); }
        catch (ActivityNotFoundException e) { toast("Install a browser to continue"); }
    }

    @android.annotation.SuppressLint("GestureBackNavigation") // API 33+ registers onBackInvoked above
    @Override public void onBackPressed() { back(); }
    private void back() {
        if (busy) return;
        if (find != null) { find.close(); return; }
        if (dirty) discard(this::home);
        else if (doc != null) home();
        else finish();
    }

    private void discard(Runnable next) {
        new AlertDialog.Builder(this).setTitle("Discard unsaved changes?")
            .setNegativeButton("Keep editing",null).setPositiveButton("Discard",(d,w) -> next.run()).show();
    }

    private void reset() {
        stopRefresh();
        list = null;
        adapter = null;
        empty = listLabel = null;
        if (find != null) find.close();
        if (screen != null)
            ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(root.getWindowToken(),0);
        root.removeAllViews();
        screen = column();
        screen.setPadding(dp(18),dp(16),dp(18),dp(14));
        root.addView(screen,FULL,FULL);
    }
    private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private void toast(String text) { Toast.makeText(this,text,Toast.LENGTH_LONG).show(); }
    private void gap(LinearLayout layout,int size) { layout.addView(new Space(this),1,dp(size)); }
    private LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(FULL,0,1); }
    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }
    private LinearLayout line(View... views) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        for (View v : views) {
            if (v instanceof TextView && !(v instanceof Button) && !(v == views[views.length-1] && views.length>1))
                l.addView(v,new LinearLayout.LayoutParams(0,AUTO,1));
            else l.addView(v,AUTO,AUTO);
        }
        return l;
    }
    private void box(View view,int color,int padding) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(16));
        view.setBackground(shape);
        int p = dp(padding);
        view.setPadding(p,p,p,p);
    }
    private TextView text(String value,int size,int color) {
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setPadding(dp(3),dp(6),dp(3),dp(6));
        return v;
    }
    private TextView strong(String value,int size) {
        TextView v = text(value,size,INK);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }
    private TextView heading(String value,int size) {
        TextView v = strong(value,size);
        v.setTypeface(Typeface.SERIF,Typeface.BOLD);
        return v;
    }
    private EditText field(String hint,int size) {
        EditText v = new EditText(this);
        v.setHint(hint);
        v.setTextSize(size);
        v.setSingleLine();
        v.setTextColor(INK);
        v.setHintTextColor(MUTED);
        return v;
    }
    private Button button(String label,int bg,Runnable click) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextSize(15);
        b.setTextColor(bg == GREEN ? WHITE : GREEN);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setStateListAnimator(null);
        box(b,bg,0);
        b.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x26000000),b.getBackground(),null));
        b.setPadding(dp(14),0,dp(14),0);
        b.setOnClickListener(v -> { if (!busy) click.run(); });
        return b;
    }
}
