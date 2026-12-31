package com.aicallagent.app;

import android.Manifest;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.telecom.Call;
import android.telecom.CallScreeningService;
import android.os.SystemClock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import com.aicallagent.app.model.IncomingCallerPolicy;
import static com.aicallagent.app.model.IncomingCallerPolicy.Result.*;

/** All calls are allowed immediately. Only an in-memory classification can authorize AI answering. */
public final class UnknownCallScreeningService extends CallScreeningService {
    private static final ExecutorService LOOKUP = Executors.newSingleThreadExecutor();
    private static final IncomingCallerPolicy classification = new IncomingCallerPolicy();
    public static boolean mayAnswer() {
        return classification.mayAnswer(SystemClock.elapsedRealtime());
    }
    public static void clearAuthorization() { classification.clearAuthorization(); }
    public static String status() { return switch (classification.result()) {
        case NONE -> "尚无来电分类"; case CHECKING -> "正在核对联系人";
        case UNKNOWN -> "陌生号码来电"; case CONTACT -> "联系人来电，保留人工接听";
        case UNAVAILABLE -> "无法核对来电身份，保留人工接听";
        case FAILED -> "联系人核对失败，保留人工接听";
    }; }
    @Override public void onScreenCall(Call.Details details) {
        respondToCall(details, new CallResponse.Builder().setDisallowCall(false).setRejectCall(false)
                .setSilenceCall(false).setSkipCallLog(false).setSkipNotification(false).build());
        if (details.getCallDirection() != Call.Details.DIRECTION_INCOMING) return;
        long current = classification.begin();
        Uri handle = details.getHandle();
        if (handle == null || !"tel".equals(handle.getScheme())
                || checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            classification.complete(current, UNAVAILABLE, SystemClock.elapsedRealtime()); return;
        }
        String number = handle.getSchemeSpecificPart();
        if (number == null || number.trim().isEmpty()) {
            classification.complete(current, UNAVAILABLE, SystemClock.elapsedRealtime()); return;
        }
        LOOKUP.execute(() -> {
            boolean known;
            try (Cursor cursor = getContentResolver().query(Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                    Uri.encode(number)), new String[]{ContactsContract.PhoneLookup._ID}, null, null, null)) {
                if (cursor == null) {
                    classification.complete(current, FAILED, SystemClock.elapsedRealtime()); return;
                }
                known = cursor.moveToFirst();
            } catch (RuntimeException failure) {
                classification.complete(current, FAILED, SystemClock.elapsedRealtime()); return;
            }
            classification.complete(current, known ? CONTACT : UNKNOWN, SystemClock.elapsedRealtime());
        });
    }
}
