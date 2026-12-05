package hu.sajat.messenger;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

/* loaded from: classes3.dex */
public final class MessageNotifications extends FirebaseMessagingService {
    @Override // com.google.firebase.messaging.FirebaseMessagingService
    public void onMessageReceived(RemoteMessage message) {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        String peer = message.getData().get("peer");
        if (user == null || !user.getUid().equals(message.getData().get("recipient")) || peer == null || !peer.matches("[A-Za-z0-9_-]{1,128}")) {
            return;
        }
        if (Build.VERSION.SDK_INT < 33 || checkSelfPermission("android.permission.POST_NOTIFICATIONS") == 0) {
            NotificationManager manager = (NotificationManager) getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel("messages", "Üzenetek", 3));
            Intent launch = new Intent(this, (Class<?>) MainActivity.class).putExtra("peer", peer).setFlags(603979776);
            PendingIntent open = PendingIntent.getActivity(this, peer.hashCode(), launch, 201326592);
            manager.notify(peer, 1, new Notification.Builder(this, "messages").setSmallIcon(R.drawable.message).setContentTitle("Új üzenet").setContentText("Koppints a beszélgetés megnyitásához.").setVisibility(0).setContentIntent(open).setAutoCancel(true).build());
        }
    }
}
