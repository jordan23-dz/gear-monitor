package kr.gearmonitor.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;

import kr.gearmonitor.core.Api;
import kr.gearmonitor.core.Engine;
import kr.gearmonitor.core.Json;

/** 대시보드 화면: PC 버전과 같은 화면(assets/web/index.html)을 앱 안에서 띄우고, 자료는 휴대폰 안의 엔진에서 가져옵니다. */
public final class MainActivity extends Activity {
    public static final String EXTRA_ITEM = "listing_id";
    private static final String PAGE = "file:///android_asset/web/index.html";
    private static final int REQ_FILE = 7;
    private WebView web;
    private ValueCallback<Uri[]> fileCallback;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        web = new WebView(this);
        setContentView(web);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setSupportMultipleWindows(false);  // target=_blank 링크도 아래 shouldOverrideUrlLoading으로 옴
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                String s = u.getScheme();
                if ("http".equals(s) || "https".equals(s)) {  // 판매 페이지 등은 휴대폰 브라우저로 엶
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, u));
                    } catch (Exception ex) {
                        toast("열 수 있는 앱이 없습니다.");
                    }
                    return true;
                }
                return false;
            }
        });
        // 확인창(confirm)·입력창(prompt)·파일 고르기(CSV 가져오기)를 쓰려면 필요
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                try {
                    startActivityForResult(params.createIntent(), REQ_FILE);
                } catch (Exception ex) {
                    fileCallback = null;
                    toast("파일을 고를 수 있는 앱이 없습니다.");
                    return false;
                }
                return true;
            }
        });
        web.loadDataWithBaseURL(null, "<html><body style='font-family:sans-serif;padding:24px;color:#666'>불러오는 중…</body></html>", "text/html", "utf-8", null);
        // 엔진 준비(처음 실행 때 규칙 적용·재판별에 시간이 걸릴 수 있음)는 화면 스레드 밖에서
        new Thread(() -> {
            try {
                AppState.api(this);
                AppState.schedule(this);
                runOnUiThread(() -> {
                    web.addJavascriptInterface(new Bridge(), "GearApp");
                    web.loadUrl(PAGE + hashFor(getIntent()));
                });
            } catch (Exception ex) {
                Log.e(AppState.TAG, "시작 실패", ex);
                runOnUiThread(() -> web.loadDataWithBaseURL(null, "<p style='padding:24px'>시작하지 못했습니다: " + ex.getMessage() + "</p>",
                        "text/html", "utf-8", null));
            }
        }, "gear-init").start();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == REQ_FILE && fileCallback != null) {
            fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
            fileCallback = null;
        }
    }

    private static String hashFor(Intent i) {
        long id = i == null ? 0 : i.getLongExtra(EXTRA_ITEM, 0);
        return id > 0 ? "#item-" + id : "";
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        long id = intent.getLongExtra(EXTRA_ITEM, 0);
        if (id > 0) web.evaluateJavascript("try{goPage('list');openItem(" + id + ")}catch(e){}", null);
        else web.evaluateJavascript("try{refresh()}catch(e){}", null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.evaluateJavascript("try{if(typeof META!=='undefined'&&META.app){refresh(false);pollProgress()}}catch(e){}", null);
        new Thread(() -> {  // 앱을 열 때 확인 주기가 지났으면 규칙·법령 확인
            AppState.checkUpdatesIfDue(this);
            runOnUiThread(() -> { if (web != null) web.evaluateJavascript("try{checkUpdates()}catch(e){}", null); });
        }, "gear-upd-resume").start();
    }

    @Override
    public void onBackPressed() {
        // 상세 패널이 열려 있으면 닫기, 아니면 앱 종료
        web.evaluateJavascript("(function(){var d=document.getElementById('drawer');if(d&&d.classList.contains('on')){closeDrawer();return '1'}return '0'})()",
                v -> {
                    if (!"\"1\"".equals(v)) MainActivity.super.onBackPressed();
                });
    }

    private void toast(String m) { runOnUiThread(() -> Toast.makeText(this, m, Toast.LENGTH_LONG).show()); }

    /** 화면(JavaScript)에서 부르는 창구: window.GearApp */
    private final class Bridge {
        @JavascriptInterface
        public String call(String path, String body) {
            Api api = AppState.api(MainActivity.this);
            String r = api.call(path, body);
            if (body != null && !body.isEmpty() && path.startsWith("/api/settings") && !path.endsWith("/test")) {
                try {
                    AppState.schedule(MainActivity.this);  // 정기 수집 간격·와이파이 설정이 바뀌었을 수 있음
                } catch (Exception ex) {
                    Log.w(AppState.TAG, "예약 갱신 실패: " + ex.getMessage());
                }
            }
            return r;
        }

        @JavascriptInterface
        public String version() { return BuildConfig.VERSION_NAME; }

        @JavascriptInterface
        public void openUrl(String url) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception ex) {
                toast("열 수 있는 앱이 없습니다.");
            }
        }

        /** 실적 보고서(엑셀)를 '다운로드' 폴더에 저장하고 보내기 창 열기 */
        @JavascriptInterface
        public void exportReport(String start, String end, String org) {
            try {
                Object[] r = AppState.api(MainActivity.this).exportReport(start, end, org);
                saveAndShare((String) r[0], "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", (byte[]) r[1], "실적 보고서 보내기");
            } catch (Exception ex) {
                toast("저장 실패: " + ex.getMessage());
            }
        }

        /** 처리 기록(.gmdata)을 '다운로드' 폴더에 저장하고 보내기 창 열기 */
        @JavascriptInterface
        public void exportRecords() {
            try {
                saveAndShare(kr.gearmonitor.core.Records.fileName(), "application/octet-stream",
                        AppState.api(MainActivity.this).exportRecords(), "처리 기록 보내기");
            } catch (Exception ex) {
                toast("저장 실패: " + ex.getMessage());
            }
        }

        private void saveAndShare(String name, String mime, byte[] data, String title) throws Exception {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download");
            ContentResolver cr = getContentResolver();
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IllegalStateException("파일을 만들 수 없습니다.");
            try (OutputStream o = cr.openOutputStream(uri)) {
                if (o == null) throw new IllegalStateException("파일을 열 수 없습니다.");
                o.write(data);
            }
            toast("다운로드 폴더에 저장했습니다: " + name);
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType(mime);
            share.putExtra(Intent.EXTRA_STREAM, uri);
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            runOnUiThread(() -> startActivity(Intent.createChooser(share, title)));
        }

        /** 목록을 엑셀(.xlsx)로 '다운로드' 폴더에 저장하고 보내기 창 열기 */
        @JavascriptInterface
        public void exportXlsx(String query) {
            String name = "불법어구_탐지목록_" + new SimpleDateFormat("yyyyMMdd_HHmm", Locale.ROOT).format(new Date()) + ".xlsx";
            String mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            try {
                byte[] data = AppState.api(MainActivity.this).exportXlsx(query);
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download");
                ContentResolver cr = getContentResolver();
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri == null) throw new IllegalStateException("파일을 만들 수 없습니다.");
                try (OutputStream o = cr.openOutputStream(uri)) {
                    if (o == null) throw new IllegalStateException("파일을 열 수 없습니다.");
                    o.write(data);
                }
                toast("다운로드 폴더에 저장했습니다: " + name);
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType(mime);
                share.putExtra(Intent.EXTRA_STREAM, uri);
                share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                runOnUiThread(() -> startActivity(Intent.createChooser(share, "탐지 목록 보내기")));
            } catch (Exception ex) {
                toast("저장 실패: " + ex.getMessage());
            }
        }

        /** 목록을 CSV로 '다운로드' 폴더에 저장(예전 방식) */
        @JavascriptInterface
        public void exportCsv(String query) {
            String csv = AppState.api(MainActivity.this).exportCsv(query);
            String name = "불법어구_탐지목록_" + new SimpleDateFormat("yyyyMMdd_HHmm", Locale.ROOT).format(new Date()) + ".csv";
            try {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, "text/csv");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download");
                ContentResolver cr = getContentResolver();
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri == null) throw new IllegalStateException("파일을 만들 수 없습니다.");
                try (OutputStream o = cr.openOutputStream(uri)) {
                    if (o == null) throw new IllegalStateException("파일을 열 수 없습니다.");
                    o.write(csv.getBytes(StandardCharsets.UTF_8));
                }
                toast("다운로드 폴더에 저장했습니다: " + name);
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("text/csv");
                share.putExtra(Intent.EXTRA_STREAM, uri);
                share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                runOnUiThread(() -> startActivity(Intent.createChooser(share, "탐지 목록 보내기")));
            } catch (Exception ex) {
                toast("저장 실패: " + ex.getMessage());
            }
        }

        /** 증거 파일(JSON) 내용 보기 */
        @JavascriptInterface
        public void openEvidence(long id) {
            Engine e = AppState.engine(MainActivity.this);
            Map<String, Object> d = e.store.get(id);
            String path = d == null ? null : Json.str(d.get("evidence_path"), null);
            String text;
            try {
                text = path == null ? "증거 파일이 없습니다." : "SHA-256: " + d.get("evidence_hash") + "\n\n"
                        + new String(Files.readAllBytes(new File(e.root, path).toPath()), StandardCharsets.UTF_8);
            } catch (Exception ex) {
                text = "증거 파일을 읽지 못했습니다: " + ex.getMessage();
            }
            final String body = text;
            runOnUiThread(() -> {
                TextView tv = new TextView(MainActivity.this);
                tv.setText(body);
                tv.setTextIsSelectable(true);
                tv.setPadding(40, 30, 40, 30);
                tv.setTextSize(12);
                ScrollView sv = new ScrollView(MainActivity.this);
                sv.addView(tv);
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("증거 파일 #" + id)
                        .setView(sv)
                        .setPositiveButton("닫기", null)
                        .setNeutralButton("공유", (dlg, w) -> {
                            Intent s = new Intent(Intent.ACTION_SEND);
                            s.setType("text/plain");
                            s.putExtra(Intent.EXTRA_SUBJECT, "불법어구 탐지 증거 #" + id);
                            s.putExtra(Intent.EXTRA_TEXT, body);
                            startActivity(Intent.createChooser(s, "증거 보내기"));
                        })
                        .show();
            });
        }
    }
}
