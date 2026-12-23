package com.ianbaron.zene;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.media3.common.util.UnstableApi;
import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import org.json.JSONObject;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

@UnstableApi
public final class ScrobbleWorker extends Worker {
    private static final String ACCOUNT = "account";

    public ScrobbleWorker(@NonNull Context context, @NonNull WorkerParameters parameters) {
        super(context, parameters);
    }

    static void schedule(Context context, String account) {
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(ScrobbleWorker.class)
                .setInputData(new Data.Builder().putString(ACCOUNT, account).build())
                .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build();
        WorkManager.getInstance(context).enqueueUniqueWork("zene-scrobbles-" + account,
                ExistingWorkPolicy.APPEND_OR_REPLACE, request);
    }

    static void schedulePending(Context context, NativeStore store) {
        try {
            String account = store.account(store.config());
            if (store.firstScrobble(account) != null) schedule(context, account);
        } catch (Exception ignored) { }
    }

    interface Sender { boolean send(JSONObject config, String id); }

    static boolean drain(NativeStore store, String account, Sender sender, BooleanSupplier stopped) throws Exception {
        while (!stopped.getAsBoolean()) {
            JSONObject config;
            try { config = store.config(); }
            catch (Exception e) { return true; }
            if (!account.equals(store.account(config))) return true;
            JSONObject event = store.firstScrobble(account);
            if (event == null) return true;
            if (!sender.send(config, event.getString("id"))) return false;
            store.acknowledgeScrobble(account, event.getString("eventId"));
        }
        return false;
    }

    @NonNull @Override public Result doWork() {
        String account = getInputData().getString(ACCOUNT);
        if (account == null) return Result.failure();
        NativeStore store = new NativeStore(getApplicationContext());
        NativeBackend backend = new NativeBackend(store);
        try {
            return drain(store, account, backend::scrobble, this::isStopped) ? Result.success() : Result.retry();
        } catch (Exception e) {
            return Result.retry();
        }
    }
}
