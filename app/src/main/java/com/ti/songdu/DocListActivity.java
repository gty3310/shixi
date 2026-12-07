package com.ti.songdu;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 导入阅读器第 3 步：「我的文档」——导入入口、导入确认页、文档列表（DESIGN §2.1/§2.2/§2.6）。
 *
 *  - 导入：本机 TXT／Markdown 文件，或直接粘贴文字（可选按 Markdown 收）。
 *    PDF／EPUB 由 DocImporter 明示「还在做」（第 7 步）。解析在后台线程，不卡界面。
 *  - 确认页：章数、字数、各章标题与字数、自动分段注记一次性展示；可改书名；
 *    Markdown 可换切章层级重切；同一份文字已导入过时提示，可「打开已有」或「仍作新书导入」。
 *    用户确认才落盘（DocStore.add）——章表自此冻结。
 *  - 列表：标题、章数字数、读到第几章（BookPosition）、累计遍数（chapter_stats 现行口径，只读）；
 *    点一行接着读（阅读页按本书位置恢复）；「目录」跳到某一章；「⋯」改名／删除（删除留墓碑、不删账与笔记）。
 *
 * 本页不写任何遍数与统计；位置只由阅读页经 BookPosition 写。
 */
public class DocListActivity extends Activity {

    private static final int REQ_PICK = 41;

    private LinearLayout rowsBox;
    private TextView emptyHint;

    /** 待确认的导入：源（文件字节或粘贴文字）留着，换切章层级时重切用 */
    private static final class Pending {
        String fileName;     // 文件导入时有
        byte[] bytes;        // 文件导入时有
        String pasted;       // 粘贴时有
        boolean markdown;
        int mdLevel;         // 0＝取文中最浅
        DocImporter.Format format; // 粘贴为 null
        DocModel model;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderList(); // 读到哪、遍数可能刚在阅读页变过
    }

    // ---------- 界面 ----------

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.paper));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(10), dp(16), dp(10));
        TextView back = new TextView(this);
        back.setText("‹ 返回");
        back.setTextSize(16);
        back.setTextColor(getColor(R.color.accent));
        back.setPadding(dp(8), dp(6), dp(12), dp(6));
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        TextView title = new TextView(this);
        title.setText("我的文档");
        title.setTextSize(19);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(getColor(R.color.ink));
        bar.addView(title);
        root.addView(bar);

        ScrollView scroll = new ScrollView(this);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(4), dp(16), dp(24));
        scroll.addView(page);
        root.addView(scroll);

        page.addView(smallText("把自己的文字导进来分章阅读：支持 TXT、Markdown 文件，也可以直接粘贴。"
                + "文字只存在这台手机里。PDF、EPUB 还在做。"));
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(12);
        btns.setLayoutParams(bLp);
        Button pick = pillButton("导入文件", true);
        pick.setOnClickListener(v -> pickFile());
        btns.addView(pick);
        Button paste = pillButton("粘贴文字", false);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        pLp.leftMargin = dp(10);
        paste.setLayoutParams(pLp);
        paste.setOnClickListener(v -> showPasteDialog());
        btns.addView(paste);
        page.addView(btns);

        emptyHint = smallText("还没有导入过文档。");
        LinearLayout.LayoutParams eLp = (LinearLayout.LayoutParams) emptyHint.getLayoutParams();
        eLp.topMargin = dp(24);
        page.addView(emptyHint);

        rowsBox = new LinearLayout(this);
        rowsBox.setOrientation(LinearLayout.VERTICAL);
        page.addView(rowsBox);
        return root;
    }

    private void renderList() {
        rowsBox.removeAllViews();
        List<DocRegistry.Entry> docs = new ArrayList<>(DocStore.get(this).live());
        Collections.sort(docs, (a, b) -> Long.compare(b.importedAt, a.importedAt));
        emptyHint.setVisibility(docs.isEmpty() ? View.VISIBLE : View.GONE);
        ChapterStatsStore stats = ChapterStatsStore.get(this);
        for (DocRegistry.Entry e : docs) {
            BookPositionTable.Rec pos = BookPosition.forKey(this, e.bookId);
            int readCh = pos != null ? pos.chapter : -1;
            rowsBox.addView(docRow(e, DocSummary.rowLine(e.chapters, e.chars, readCh,
                    stats.bookTotal(e.bookId))));
        }
    }

    private View docRow(DocRegistry.Entry e, String sub) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_bg);
        card.setPadding(dp(14), dp(12), dp(14), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        card.setLayoutParams(lp);
        card.setOnClickListener(v -> openReader(e.bookId, null));

        TextView t = new TextView(this);
        t.setText(e.title);
        t.setTextSize(16);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(getColor(R.color.ink));
        card.addView(t);
        TextView s = smallText(sub);
        card.addView(s);

        LinearLayout acts = new LinearLayout(this);
        acts.setOrientation(LinearLayout.HORIZONTAL);
        acts.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        acts.setPadding(0, dp(6), 0, 0);
        acts.addView(linkText("接着读", v -> openReader(e.bookId, null)));
        acts.addView(linkText("目录", v -> showChapters(e)));
        acts.addView(linkText("⋯", v -> showDocMenu(e)));
        card.addView(acts);
        return card;
    }

    // ---------- 阅读 ----------

    /** sentId 为空＝接着读（阅读页按本书位置恢复）；否则跳到那一句（目录进章） */
    private void openReader(String bookId, String sentId) {
        Intent i = new Intent(this, ReaderActivity.class)
                .putExtra(ReaderActivity.EXTRA_TRACK_ID, bookId);
        if (sentId != null) i.putExtra(ReaderActivity.EXTRA_SCROLL_SENT_ID, sentId);
        startActivity(i);
    }

    private void showChapters(DocRegistry.Entry e) {
        final String bookId = e.bookId;
        new Thread(() -> {
            ContentRepo.Book b = ContentRepo.load(getApplicationContext(), bookId);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (b == null || b.chapters.isEmpty()) {
                    Toast.makeText(this, "这份文档打不开了", Toast.LENGTH_SHORT).show();
                    return;
                }
                String[] names = new String[b.chapters.size()];
                for (int i = 0; i < names.length; i++) {
                    ContentRepo.Chapter c = b.chapters.get(i);
                    names[i] = (i + 1) + ". " + c.title;
                }
                new AlertDialog.Builder(this)
                        .setTitle(e.title)
                        .setItems(names, (d, w) -> {
                            ContentRepo.Chapter c = b.chapters.get(w);
                            openReader(bookId, c.sentences.isEmpty() ? null : c.sentences.get(0).id);
                        })
                        .setNegativeButton("关闭", null)
                        .show();
            });
        }).start();
    }

    private void showDocMenu(DocRegistry.Entry e) {
        new AlertDialog.Builder(this)
                .setTitle(e.title)
                .setItems(new String[]{"改名", "删除"}, (d, w) -> {
                    if (w == 0) showRename(e); else confirmDelete(e);
                })
                .show();
    }

    private void showRename(DocRegistry.Entry e) {
        EditText et = new EditText(this);
        et.setText(e.title);
        et.setSingleLine(true);
        et.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this)
                .setTitle("改名")
                .setView(padded(et))
                .setPositiveButton("保存", (d, w) -> {
                    if (DocStore.get(this).rename(e.bookId, et.getText().toString())) {
                        renderList();
                    } else {
                        Toast.makeText(this, "没改成：书名不能为空", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmDelete(DocRegistry.Entry e) {
        new AlertDialog.Builder(this)
                .setTitle("删除《" + e.title + "》？")
                .setMessage("删掉的是这份文档的文字；读过的遍数和写过的笔记都还在。")
                .setPositiveButton("删除", (d, w) -> {
                    // 删的正是朗读中的那本时，先停朗读源（切走补记照常入账）再删正文
                    if (PlayerService.instance != null) {
                        PlayerService.instance.stopReadAloudIfBook(e.bookId);
                    }
                    DocStore.get(this).delete(e.bookId);
                    renderList();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------- 导入 ----------

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        // 不少文件管理器把 .md 标成 octet-stream，按 MIME 筛会筛掉；一律放行、按扩展名判
        i.setType("*/*");
        startActivityForResult(i, REQ_PICK);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String name = null;
        long size = -1;
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int si = c.getColumnIndex(OpenableColumns.SIZE);
                if (ni >= 0) name = c.getString(ni);
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
            }
        } catch (Exception ignored) {
        }
        final String fileName = name != null ? name : "未命名.txt";
        DocImporter.Format f = DocImporter.formatOf(fileName);
        if (f == null) {
            showError("这种文件还不能导入：目前支持 TXT、Markdown（.txt / .md），PDF、EPUB 还在做。");
            return;
        }
        try {
            if (size >= 0) DocImporter.checkFileSize(f, size); // 读之前先拦超大文件
        } catch (DocImportError e) {
            showError(e.getMessage());
            return;
        }
        Toast.makeText(this, "正在读取…", Toast.LENGTH_SHORT).show();
        final DocImporter.Format format = f;
        new Thread(() -> {
            Pending p = new Pending();
            p.fileName = fileName;
            p.format = format;
            p.markdown = format == DocImporter.Format.MARKDOWN;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new DocImportError(DocImportError.Kind.BROKEN, "文件打不开");
                p.bytes = IoUtil.readAll(in);
                DocImporter.checkFileSize(format, p.bytes.length); // 大小未知时读完再拦
                p.model = DocImporter.importFile(fileName, p.bytes, 0);
                runOnUiThread(() -> showConfirm(p));
            } catch (DocImportError e) {
                runOnUiThread(() -> showError(e.getMessage()));
            } catch (Exception e) {
                runOnUiThread(() -> showError("文件读取失败：" + e.getMessage()));
            }
        }).start();
    }

    private void showPasteDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        EditText title = new EditText(this);
        title.setHint("书名（可不填）");
        title.setSingleLine(true);
        box.addView(title);
        EditText body = new EditText(this);
        body.setHint("把文字粘贴到这里");
        body.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        body.setMinLines(5);
        body.setMaxLines(10);
        body.setGravity(Gravity.TOP | Gravity.START);
        box.addView(body);
        CheckBox md = new CheckBox(this);
        md.setText("按 Markdown 收（用 # 标题切章）");
        box.addView(md);
        new AlertDialog.Builder(this)
                .setTitle("粘贴文字")
                .setView(padded(box))
                .setPositiveButton("下一步", (d, w) -> {
                    Pending p = new Pending();
                    p.pasted = body.getText().toString();
                    p.markdown = md.isChecked();
                    String t = title.getText().toString().trim();
                    parsePasted(p, t.isEmpty() ? null : t);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void parsePasted(Pending p, String title) {
        new Thread(() -> {
            try {
                p.model = DocImporter.importPasted(p.pasted, p.markdown, p.mdLevel, title);
                runOnUiThread(() -> showConfirm(p));
            } catch (DocImportError e) {
                runOnUiThread(() -> showError(e.getMessage()));
            }
        }).start();
    }

    /** Markdown 换一级切章：在「文中最浅级」起往下三级之间轮换，切出来再给用户看 */
    private void reparseNextLevel(Pending p, String keepTitle) {
        new Thread(() -> {
            try {
                String text = p.pasted;
                if (text == null) {
                    DocText.Decoded d = DocText.decode(p.bytes);
                    text = d != null ? d.text : "";
                }
                int base = DocParser.shallowestHeadingLevel(text);
                int cur = p.mdLevel > 0 ? p.mdLevel : base;
                int next = cur + 1;
                if (next > Math.min(6, base + 2)) next = base;
                p.mdLevel = next;
                p.model = p.pasted != null
                        ? DocImporter.importPasted(p.pasted, true, next, keepTitle)
                        : DocImporter.importFile(p.fileName, p.bytes, next);
                if (keepTitle != null) p.model.title = keepTitle;
                runOnUiThread(() -> showConfirm(p));
            } catch (DocImportError e) {
                runOnUiThread(() -> showError(e.getMessage()));
            }
        }).start();
    }

    /** 导入确认页：切分结果一次性展示，确认才落盘（章表自此冻结） */
    private void showConfirm(Pending p) {
        if (isFinishing()) return;
        DocModel m = p.model;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        EditText title = new EditText(this);
        title.setText(m.title);
        title.setSingleLine(true);
        box.addView(title);

        TextView head = new TextView(this);
        head.setText(DocSummary.header(m));
        head.setTextSize(14);
        head.setTextColor(getColor(R.color.ink));
        head.setPadding(0, dp(8), 0, dp(6));
        box.addView(head);

        DocRegistry.Entry dup = DocStore.get(this).findDuplicate(m);
        if (dup != null) {
            TextView warn = new TextView(this);
            warn.setText("这份文字已经导入过（《" + dup.title + "》）。可以打开已有的，"
                    + "也可以仍作一本新书导入——新书从头记，旧书的遍数留在旧书名下。");
            warn.setTextSize(13);
            warn.setTextColor(getColor(R.color.accent));
            warn.setPadding(0, 0, 0, dp(6));
            box.addView(warn);
        }

        StringBuilder sb = new StringBuilder();
        for (String line : DocSummary.chapterLines(m)) sb.append(line).append('\n');
        TextView list = new TextView(this);
        list.setText(sb.toString().trim());
        list.setTextSize(13);
        list.setTextColor(getColor(R.color.muted));
        ScrollView sv = new ScrollView(this);
        sv.addView(list);
        sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.min(dp(320), getResources().getDisplayMetrics().heightPixels / 2)));
        box.addView(sv);

        TextView foot = new TextView(this);
        foot.setText("确认后章节就定下了，以后不再重切；切得不对可以删掉重导。");
        foot.setTextSize(12);
        foot.setTextColor(getColor(R.color.muted));
        foot.setPadding(0, dp(6), 0, 0);
        box.addView(foot);

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("导入确认")
                .setView(padded(box))
                .setNegativeButton("取消", null);
        if (dup != null) {
            b.setPositiveButton("仍作新书导入", (d, w) -> commit(p, title.getText().toString()));
            b.setNeutralButton("打开已有", (d, w) -> openReader(dup.bookId, null));
        } else {
            b.setPositiveButton("确认导入", (d, w) -> commit(p, title.getText().toString()));
            if (p.markdown) {
                b.setNeutralButton("换一级标题切章", (d, w) -> {
                    String t = title.getText().toString().trim();
                    reparseNextLevel(p, t.isEmpty() ? null : t);
                });
            }
        }
        b.show();
    }

    private void commit(Pending p, String title) {
        String t = title == null ? "" : title.trim();
        if (!t.isEmpty()) p.model.title = t;
        new Thread(() -> {
            try {
                DocRegistry.Entry e = DocStore.get(getApplicationContext()).add(p.model, p.format);
                runOnUiThread(() -> {
                    renderList();
                    Toast.makeText(this, "已导入《" + e.title + "》", Toast.LENGTH_SHORT).show();
                    openReader(e.bookId, null);
                });
            } catch (DocImportError e) {
                runOnUiThread(() -> showError(e.getMessage()));
            }
        }).start();
    }

    private void showError(String msg) {
        if (isFinishing()) return;
        new AlertDialog.Builder(this)
                .setTitle("没能导入")
                .setMessage(msg == null || msg.isEmpty() ? "文件读取失败" : msg)
                .setPositiveButton("知道了", null)
                .show();
    }

    // ---------- 小工具 ----------

    private View padded(View v) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(v);
        return wrap;
    }

    private TextView smallText(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(getColor(R.color.muted));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        t.setLayoutParams(lp);
        return t;
    }

    private TextView linkText(String s, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(14);
        t.setTextColor(getColor(R.color.accent));
        t.setPadding(dp(14), dp(6), dp(4), dp(4));
        t.setOnClickListener(l);
        return t;
    }

    private Button pillButton(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(14);
        b.setBackgroundResource(primary ? R.drawable.pill_ink : R.drawable.pill_outline);
        b.setTextColor(primary ? 0xFFFFFFFF : getColor(R.color.ink));
        b.setPadding(dp(18), 0, dp(18), 0);
        b.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
