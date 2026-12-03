package kr.gearmonitor.app;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.util.Log;

import java.util.List;

import kr.gearmonitor.core.Engine;

/**
 * 정기 수집(백그라운드). 안드로이드는 백그라운드 작업 시간을 약 10분으로 제한하므로
 * 한 번에 검색어 일부(기본 6개)만 돌고, 다음 차례에 이어서 돕니다(회전 수집).
 */
public final class CollectJob extends JobService {
    private volatile Thread worker;

    @Override
    public boolean onStartJob(JobParameters params) {
        worker = new Thread(() -> {
            boolean retry = false;
            try {
                Engine e = AppState.engine(this);
                AppState.checkUpdatesIfDue(this);  // 탐지 규칙 새 버전·법령 개정 확인(하루 한 번 등)
                if (e.isRunning()) return;  // '지금 수집'이 돌고 있으면 이번 차례는 건너뜀
                List<String> batch = e.nextBatch();
                e.collect(batch, null);
                retry = e.networkDown != null;  // 인터넷이 끊겨 멈췄으면 나중에 다시
                AppState.notifyNewHigh(this);
            } catch (Exception ex) {
                Log.w(AppState.TAG, "정기 수집 실패: " + ex.getMessage());
            } finally {
                jobFinished(params, retry);
            }
        }, "gear-job");
        worker.start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        // 시스템이 중단시킴(시간 초과·네트워크 끊김) → 다음 차례에 이어서
        Thread t = worker;
        if (t != null) t.interrupt();
        return true;
    }
}
