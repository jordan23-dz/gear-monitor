package kr.gearmonitor.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.List;
import java.util.Map;

import kr.gearmonitor.core.Engine;
import kr.gearmonitor.core.Json;
import kr.gearmonitor.core.Share;

/**
 * 다른 앱(당근·번개장터·쿠팡·테무·밴드·브라우저 등)의 '공유' → '불법어구 모니터링'을 누르면
 * 그 판매글을 바로 탐지하고 등록합니다.
 */
public final class ShareActivity extends Activity {
    private TextView title, body;
    private ProgressBar spin;
    private Button open, close;
    private long listingId;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        title = new TextView(this);
        title.setTextSize(18);
        title.setText("판매글 확인 중…");
        spin = new ProgressBar(this);
        body = new TextView(this);
        body.setTextSize(14);
        body.setPadding(0, pad / 2, 0, pad / 2);
        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.END);
        open = new Button(this);
        open.setText("목록에서 보기");
        open.setVisibility(View.GONE);
        close = new Button(this);
        close.setText("닫기");
        buttons.addView(open);
        buttons.addView(close);
        root.addView(title);
        root.addView(spin);
        root.addView(body);
        root.addView(buttons);
        setContentView(root);
        close.setOnClickListener(v -> finish());
        open.setOnClickListener(v -> {
            Intent i = new Intent(this, MainActivity.class);
            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            i.putExtra(MainActivity.EXTRA_ITEM, listingId);
            startActivity(i);
            finish();
        });

        Intent in = getIntent();
        String text = in.getStringExtra(Intent.EXTRA_TEXT);
        String subject = in.getStringExtra(Intent.EXTRA_SUBJECT);
        if ((text == null || text.trim().isEmpty()) && (subject == null || subject.trim().isEmpty())) {
            show("공유받은 내용이 없습니다", "글이나 주소를 공유해 주세요.", false);
            return;
        }
        new Thread(() -> register(subject, text), "gear-share").start();
    }

    @SuppressWarnings("unchecked")
    private void register(String subject, String text) {
        try {
            Map<String, Object> row = Share.fromShared(subject, text, true);
            Engine e = AppState.engine(this);
            Object[] r = e.process(Engine.manualItem(row), true);
            listingId = (Long) r[0];
            Map<String, Object> a = (Map<String, Object>) r[2];
            StringBuilder sb = new StringBuilder();
            sb.append(Json.str(row.get("title"), "")).append("\n\n");
            sb.append("위험도: ").append(a.get("level")).append(" (").append(a.get("score")).append("점)\n");
            List<Object> matches = Json.list(a.get("matches"));
            if (matches.isEmpty()) sb.append("일치하는 단속 대상 없음 — 담당자 검토 필요\n");
            for (Object m : matches) {
                Map<String, Object> mm = Json.map(m);
                sb.append("· ").append(mm.get("name")).append(" (").append(String.join(", ", Json.strings(mm.get("evidence")))).append(")\n");
            }
            List<String> removed = Json.strings(a.get("seller_removed"));
            if (!removed.isEmpty()) sb.append("\n판매자·상점 이름으로 보고 뺀 부분: ").append(String.join(", ", removed)).append("\n");
            show(((Boolean) r[1] ? "등록했습니다" : "이미 등록된 글입니다(갱신)") + " · #" + listingId, sb.toString(), true);
            AppState.notifyNewHigh(this);
        } catch (Exception ex) {
            show("등록하지 못했습니다", ex.getMessage(), false);
        }
    }

    private void show(String t, String b, boolean canOpen) {
        runOnUiThread(() -> {
            spin.setVisibility(View.GONE);
            title.setText(t);
            body.setText(b);
            open.setVisibility(canOpen ? View.VISIBLE : View.GONE);
        });
    }
}
