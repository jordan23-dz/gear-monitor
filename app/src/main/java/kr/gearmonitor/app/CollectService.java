package kr.gearmonitor.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import java.util.List;
import java.util.Map;

import kr.gearmonitor.core.Engine;
import kr.gearmonitor.core.Json;

/** '지금 수집'(전체 검색어). 화면을 꺼도 끝까지 돌 수 있게 알림을 띄운 채 실행합니다. */
public final class CollectService extends Service {
    private static final int NOTI_ID = 1000;

    public static void start(Context ctx) {
        Intent i = new Intent(ctx, CollectService.class);
        ctx.startForegroundService(i);
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private Notification progress(String text) {
        return new Notification.Builder(this, AppState.CH_PROGRESS)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("불법어구 판매글 수집 중")
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(AppState.openApp(this, 0))
                .build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = progress("준비 중…");
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTI_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(NOTI_ID, n);
        new Thread(this::run, "gear-collect").start();
        return START_NOT_STICKY;
    }

    private void run() {
        Engine e = AppState.engine(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        Thread ticker = new Thread(() -> {  // 진행 상황을 알림에 표시
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException ex) {
                    return;
                }
                try {
                    if (nm != null) nm.notify(NOTI_ID, progress(Json.str(e.progress.get("message"), "")));
                } catch (SecurityException ignored) {}
            }
        });
        ticker.start();
        String result;
        try {
            List<Map<String, Object>> summary = e.collect(null, null);
            int added = 0;
            for (Map<String, Object> s : summary) added += Json.num(s.get("new"), 0);
            result = (e.networkDown != null ? "인터넷 연결이 끊겨 중간에 멈췄습니다. " : "수집 완료. ") + "새 판매글 " + added + "건";
        } catch (Exception ex) {
            result = "수집 실패: " + ex.getMessage();
            Log.w(AppState.TAG, result);
        } finally {
            ticker.interrupt();
        }
        AppState.notifyNewHigh(this);
        if (nm != null) {
            Notification done = new Notification.Builder(this, AppState.CH_PROGRESS)
                    .setSmallIcon(R.drawable.ic_notify)
                    .setContentTitle("불법어구 판매글 수집")
                    .setContentText(result)
                    .setContentIntent(AppState.openApp(this, 0))
                    .setAutoCancel(true)
                    .build();
            try {
                nm.notify(NOTI_ID + 1, done);
            } catch (SecurityException ignored) {}
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }
}
