package kr.gearmonitor.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import kr.gearmonitor.core.Api;
import kr.gearmonitor.core.Engine;
import kr.gearmonitor.core.Json;
import kr.gearmonitor.core.Updates;

/** 앱 전체에서 함께 쓰는 엔진·알림·정기수집 설정 */
public final class AppState {
    public static final String TAG = "GearMonitor";
    public static final String CH_ALERT = "alerts", CH_PROGRESS = "progress";
    private static final int JOB_ID = 1001;
    private static Engine engine;
    private static Api api;

    private AppState() {}

    /** 엔진 준비(처음 한 번). 시간이 걸릴 수 있으니 화면 스레드에서 부르지 마세요. */
    public static synchronized Engine engine(Context ctx) {
        if (engine == null) {
            Context app = ctx.getApplicationContext();
            try {
                String rules = readAsset(app, "illegal_gear_rules.json");
                engine = new Engine(app.getFilesDir(), rules, new AndroidDb(app));
                engine.log = m -> Log.i(TAG, m);
            } catch (IOException e) {
                throw new RuntimeException("엔진을 준비하지 못했습니다: " + e.getMessage(), e);
            }
            createChannels(app);
        }
        return engine;
    }

    public static synchronized Api api(Context ctx) {
        if (api == null) {
            Context app = ctx.getApplicationContext();
            api = new Api(engine(app), () -> CollectService.start(app));
            api.onUpdatesChecked = () -> notifyLawChanges(app);
        }
        return api;
    }

    public static String readAsset(Context ctx, String name) throws IOException {
        try (InputStream in = ctx.getAssets().open(name)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    // ---------------- 알림 ----------------
    private static void createChannels(Context ctx) {
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel a = new NotificationChannel(CH_ALERT, "고위험 탐지 알림", NotificationManager.IMPORTANCE_HIGH);
        a.setDescription("새 고위험 불법어구 판매글이 탐지되면 알립니다.");
        nm.createNotificationChannel(a);
        NotificationChannel p = new NotificationChannel(CH_PROGRESS, "수집 진행 상황", NotificationManager.IMPORTANCE_LOW);
        p.setDescription("수집 중임을 표시합니다.");
        nm.createNotificationChannel(p);
    }

    public static PendingIntent openApp(Context ctx, long listingId) {
        Intent i = new Intent(ctx, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (listingId > 0) i.putExtra(MainActivity.EXTRA_ITEM, listingId);
        return PendingIntent.getActivity(ctx, (int) listingId, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 아직 알리지 않은 새 고위험 판매글을 알림 */
    public static void notifyNewHigh(Context ctx) {
        Engine e = engine(ctx);
        if (!Json.bool(Json.map(e.cfg.get("schedule")).get("notify_high"), true)) {
            e.store.markNotified();
            return;
        }
        List<Map<String, Object>> rows = e.store.unnotifiedHigh();
        e.store.markNotified();
        if (rows.isEmpty()) return;
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm == null) return;
        Map<String, Object> first = rows.get(0);
        long id = ((Number) first.get("id")).longValue();
        String title = rows.size() == 1 ? "고위험 불법어구 판매글 탐지" : "고위험 불법어구 판매글 " + rows.size() + "건 탐지";
        String text = "[" + first.get("platform") + "] " + first.get("title") + (rows.size() > 1 ? " 외 " + (rows.size() - 1) + "건" : "");
        Notification n = new Notification.Builder(ctx, CH_ALERT)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(openApp(ctx, rows.size() == 1 ? id : 0))
                .setAutoCancel(true)
                .build();
        try {
            nm.notify(2000, n);
        } catch (SecurityException ignored) { /* 알림 권한 없음 */ }
    }

    /** 자동 업데이트 확인(주기가 지났을 때만) 후 새로 감지된 법령 개정을 알림. 화면 스레드에서 부르지 마세요. */
    public static void checkUpdatesIfDue(Context ctx) {
        try {
            if (Updates.checkIfDue(engine(ctx))) notifyLawChanges(ctx);
        } catch (Exception ex) {
            Log.w(TAG, "자동 업데이트 확인 실패: " + ex.getMessage());
        }
    }

    public static void notifyLawChanges(Context ctx) {
        List<Map<String, Object>> rows = Updates.takeNewAlerts(engine(ctx));
        if (rows.isEmpty()) return;
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm == null) return;
        StringBuilder sb = new StringBuilder();
        for (Map<String, Object> r : rows)
            sb.append(sb.length() > 0 ? "\n" : "").append(r.get("name")).append(" — ").append(r.get("anc")).append(" 공포 ").append(Json.str(r.get("kind"), ""));
        String text = sb + "\n탐지 규칙 검토가 필요합니다.";
        Notification n = new Notification.Builder(ctx, CH_ALERT)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("단속 근거 법령 개정 감지 (" + rows.size() + "건)")
                .setContentText(rows.get(0).get("name") + (rows.size() > 1 ? " 외 " + (rows.size() - 1) + "건" : "") + " — 규칙 검토 필요")
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(openApp(ctx, 0))
                .setAutoCancel(true)
                .build();
        try {
            nm.notify(3000, n);
        } catch (SecurityException ignored) { /* 알림 권한 없음 */ }
    }

    // ---------------- 정기 수집 ----------------
    public static void schedule(Context ctx) {
        Engine e = engine(ctx);
        Map<String, Object> sc = Json.map(e.cfg.get("schedule"));
        int hours = Math.max(1, Json.num(sc.get("interval_hours"), 3));
        boolean wifi = Json.bool(sc.get("wifi_only"), false);
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        if (js == null) return;
        JobInfo cur = js.getPendingJob(JOB_ID);
        int net = wifi ? JobInfo.NETWORK_TYPE_UNMETERED : JobInfo.NETWORK_TYPE_ANY;
        if (cur != null && cur.getIntervalMillis() == hours * 3600_000L && cur.getNetworkType() == net) return;  // 이미 같은 설정으로 예약됨
        JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(ctx, CollectJob.class))
                .setRequiredNetworkType(net)
                .setPeriodic(hours * 3600_000L)
                .setPersisted(true)
                .build();
        js.schedule(job);
        Log.i(TAG, "정기 수집 예약: " + hours + "시간마다" + (wifi ? "(와이파이)" : ""));
    }

    public static boolean isMainThread() {
        return android.os.Looper.myLooper() == android.os.Looper.getMainLooper();
    }

    public static int pendingFlags() {
        return PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
    }
}
