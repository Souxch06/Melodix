.class final Lcom/melodix/music/PreviewNotificationRefresh;
.super Ljava/lang/Object;
.source "PreviewNotificationRefresh"

# Smali only (zi1 is in the default package, out of reach of Java source; JVM tests stub this class).
# Republishes the MediaSession metadata and the notification from WebService's fields, exactly as
# AndBridge.recMediaStatus does after each bridge status (zi1.b does nothing while the service is not running).

.method static run()V
    .locals 1

    const/4 v0, 0x0
    invoke-static {v0}, Lzi1;->b(Z)V
    return-void
.end method
