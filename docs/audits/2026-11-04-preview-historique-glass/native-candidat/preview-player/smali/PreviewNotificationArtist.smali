.class public final Lcom/melodix/music/PreviewNotificationArtist;
.super Ljava/lang/Object;
.source "PreviewNotificationArtist.java"

# Hand-written from PreviewNotificationArtist.java (same methods, same order of checks).
# synchronized is explicit monitor-enter/exit, as d8 emits it (ART does not lock on the access flag).

.field static glassArtist:Ljava/lang/String;
.field static glassTitle:Ljava/lang/String;
.field static sentArtist:Ljava/lang/String;
.field static sentTitle:Ljava/lang/String;

.method static constructor <clinit>()V
    .locals 1

    const-string v0, ""
    sput-object v0, Lcom/melodix/music/PreviewNotificationArtist;->sentTitle:Ljava/lang/String;
    sput-object v0, Lcom/melodix/music/PreviewNotificationArtist;->sentArtist:Ljava/lang/String;
    sput-object v0, Lcom/melodix/music/PreviewNotificationArtist;->glassTitle:Ljava/lang/String;
    sput-object v0, Lcom/melodix/music/PreviewNotificationArtist;->glassArtist:Ljava/lang/String;
    return-void
.end method

.method private constructor <init>()V
    .locals 0

    invoke-direct {p0}, Ljava/lang/Object;-><init>()V
    return-void
.end method

.method static real(Ljava/lang/String;)Z
    .locals 2

    if-eqz p0, :no
    invoke-virtual {p0}, Ljava/lang/String;->trim()Ljava/lang/String;
    move-result-object v0
    invoke-virtual {v0}, Ljava/lang/String;->isEmpty()Z
    move-result v0
    if-nez v0, :no
    const-string v0, "No Track"
    invoke-virtual {p0, v0}, Ljava/lang/String;->equalsIgnoreCase(Ljava/lang/String;)Z
    move-result v1
    if-nez v1, :no
    const-string v0, "No Artist"
    invoke-virtual {p0, v0}, Ljava/lang/String;->equalsIgnoreCase(Ljava/lang/String;)Z
    move-result v1
    if-nez v1, :no
    const-string v0, "Aucun titre"
    invoke-virtual {p0, v0}, Ljava/lang/String;->equalsIgnoreCase(Ljava/lang/String;)Z
    move-result v1
    if-nez v1, :no
    const-string v0, "Lecture arrêtée"
    invoke-virtual {p0, v0}, Ljava/lang/String;->equalsIgnoreCase(Ljava/lang/String;)Z
    move-result v1
    if-nez v1, :no
    const-string v0, "Aucune lecture en cours"
    invoke-virtual {p0, v0}, Ljava/lang/String;->equalsIgnoreCase(Ljava/lang/String;)Z
    move-result v1
    if-nez v1, :no
    const/4 v0, 0x1
    return v0

    :no
    const/4 v0, 0x0
    return v0
.end method

.method public static declared-synchronized sent(Ljava/lang/String;Ljava/lang/String;)V
    .locals 2

    const-class v0, Lcom/melodix/music/PreviewNotificationArtist;
    monitor-enter v0

    :try_start_0
    sput-object p0, Lcom/melodix/music/PreviewNotificationArtist;->sentTitle:Ljava/lang/String;
    sput-object p1, Lcom/melodix/music/PreviewNotificationArtist;->sentArtist:Ljava/lang/String;
    invoke-static {p1}, Lcom/melodix/music/PreviewNotificationArtist;->real(Ljava/lang/String;)Z
    move-result v1
    if-nez v1, :store
    invoke-static {p0}, Lcom/melodix/music/PreviewNotificationArtist;->real(Ljava/lang/String;)Z
    move-result v1
    if-eqz v1, :store
    sget-object v1, Lcom/melodix/music/PreviewNotificationArtist;->glassTitle:Ljava/lang/String;
    invoke-virtual {p0, v1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v1
    if-eqz v1, :store
    sget-object p1, Lcom/melodix/music/PreviewNotificationArtist;->glassArtist:Ljava/lang/String;

    :store
    sput-object p1, Lcom/melodix/music/WebService;->u:Ljava/lang/String;
    :try_end_0
    .catchall {:try_start_0 .. :try_end_0} :catchall_0

    monitor-exit v0
    return-void

    :catchall_0
    move-exception v1
    monitor-exit v0
    throw v1
.end method

.method public static declared-synchronized glass(Ljava/lang/String;Ljava/lang/String;)Z
    .locals 3

    const-class v0, Lcom/melodix/music/PreviewNotificationArtist;
    monitor-enter v0

    :try_start_0
    const/4 v2, 0x0
    invoke-static {p0}, Lcom/melodix/music/PreviewNotificationArtist;->real(Ljava/lang/String;)Z
    move-result v1
    if-eqz v1, :done
    invoke-static {p1}, Lcom/melodix/music/PreviewNotificationArtist;->real(Ljava/lang/String;)Z
    move-result v1
    if-eqz v1, :done
    sget-object v1, Lcom/melodix/music/PreviewNotificationArtist;->glassTitle:Ljava/lang/String;
    invoke-virtual {p0, v1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v1
    if-eqz v1, :changed
    sget-object v1, Lcom/melodix/music/PreviewNotificationArtist;->glassArtist:Ljava/lang/String;
    invoke-virtual {p1, v1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v1
    if-nez v1, :done

    :changed
    sput-object p0, Lcom/melodix/music/PreviewNotificationArtist;->glassTitle:Ljava/lang/String;
    sput-object p1, Lcom/melodix/music/PreviewNotificationArtist;->glassArtist:Ljava/lang/String;
    sget-object v1, Lcom/melodix/music/PreviewNotificationArtist;->sentArtist:Ljava/lang/String;
    invoke-static {v1}, Lcom/melodix/music/PreviewNotificationArtist;->real(Ljava/lang/String;)Z
    move-result v1
    if-nez v1, :done
    sget-object v1, Lcom/melodix/music/PreviewNotificationArtist;->sentTitle:Ljava/lang/String;
    invoke-virtual {p0, v1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v1
    if-eqz v1, :done
    sget-object v1, Lcom/melodix/music/WebService;->v:Ljava/lang/String;
    invoke-virtual {p0, v1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v1
    if-eqz v1, :done
    sput-object p1, Lcom/melodix/music/WebService;->u:Ljava/lang/String;
    const/4 v2, 0x1
    :try_end_0
    .catchall {:try_start_0 .. :try_end_0} :catchall_0

    :done
    monitor-exit v0
    return v2

    :catchall_0
    move-exception v1
    monitor-exit v0
    throw v1
.end method
