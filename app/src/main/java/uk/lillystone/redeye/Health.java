package uk.lillystone.redeye;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.pm.PackageManager;
import android.health.connect.AggregateRecordsRequest;
import android.health.connect.AggregateRecordsResponse;
import android.health.connect.HealthConnectException;
import android.health.connect.HealthConnectManager;
import android.health.connect.InsertRecordsResponse;
import android.health.connect.TimeInstantRangeFilter;
import android.health.connect.datatypes.Metadata;
import android.health.connect.datatypes.SleepSessionRecord;
import android.health.connect.datatypes.StepsRecord;
import android.os.OutcomeReceiver;
import java.time.Instant;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Health Connect, which is how Samsung Health and Red Eye can swap figures. Needs Android 14. */
@TargetApi(34)
final class Health {
    static final String WRITE = "android.permission.health.WRITE_SLEEP", STEPS = "android.permission.health.READ_STEPS";
    private Health() { }
    static boolean may(Context c, String p) { return c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    static boolean writeSleep(Context c, String id, long from, long to) {
        HealthConnectManager m = c.getSystemService(HealthConnectManager.class); if (m == null || !may(c, WRITE) || to <= from) return false;
        SleepSessionRecord r = new SleepSessionRecord.Builder(new Metadata.Builder().setClientRecordId("redeye-" + id).setClientRecordVersion(System.currentTimeMillis()).build(), Instant.ofEpochMilli(from), Instant.ofEpochMilli(to)).setTitle("Red Eye").build();
        CountDownLatch done = new CountDownLatch(1); boolean[] ok = {false};
        m.insertRecords(Collections.singletonList(r), Runnable::run, new OutcomeReceiver<InsertRecordsResponse, HealthConnectException>() {
            @Override public void onResult(InsertRecordsResponse x) { ok[0] = true; done.countDown(); }
            @Override public void onError(HealthConnectException e) { done.countDown(); } });
        try { done.await(4, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        return ok[0];
    }
    static long steps(Context c, long from, long to) {
        HealthConnectManager m = c.getSystemService(HealthConnectManager.class); if (m == null || !may(c, STEPS)) return -1;
        AggregateRecordsRequest<Long> q = new AggregateRecordsRequest.Builder<Long>(new TimeInstantRangeFilter.Builder().setStartTime(Instant.ofEpochMilli(from)).setEndTime(Instant.ofEpochMilli(to)).build()).addAggregationType(StepsRecord.STEPS_COUNT_TOTAL).build();
        CountDownLatch done = new CountDownLatch(1); long[] n = {-1};
        m.aggregate(q, Runnable::run, new OutcomeReceiver<AggregateRecordsResponse<Long>, HealthConnectException>() {
            @Override public void onResult(AggregateRecordsResponse<Long> x) { Long v = x.get(StepsRecord.STEPS_COUNT_TOTAL); n[0] = v == null ? -1 : v; done.countDown(); }
            @Override public void onError(HealthConnectException e) { done.countDown(); } });
        try { done.await(3, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        return n[0];
    }
}
