.class public Lcom/melodix/music/SettingsDiag;
.super Ljava/lang/Object;
# Diagnostic only: logs fixed labels and counts to logcat tag MDXDIAG. No payload text is logged.

.method public static log(Ljava/lang/String;)V
    .locals 1
    const-string v0, "MDXDIAG"
    invoke-static {v0, p0}, Landroid/util/Log;->i(Ljava/lang/String;Ljava/lang/String;)I
    return-void
.end method

.method public static logInt(Ljava/lang/String;I)V
    .locals 2
    new-instance v0, Ljava/lang/StringBuilder;
    invoke-direct {v0, p0}, Ljava/lang/StringBuilder;-><init>(Ljava/lang/String;)V
    invoke-virtual {v0, p1}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;
    invoke-virtual {v0}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
    move-result-object v1
    invoke-static {v1}, Lcom/melodix/music/SettingsDiag;->log(Ljava/lang/String;)V
    return-void
.end method

.method public static logLen(Ljava/lang/String;Ljava/lang/String;)V
    .locals 2
    :try_start
    new-instance v0, Lorg/json/JSONArray;
    invoke-direct {v0, p1}, Lorg/json/JSONArray;-><init>(Ljava/lang/String;)V
    invoke-virtual {v0}, Lorg/json/JSONArray;->length()I
    move-result v0
    invoke-static {p0, v0}, Lcom/melodix/music/SettingsDiag;->logInt(Ljava/lang/String;I)V
    :try_end
    .catch Lorg/json/JSONException; {:try_start .. :try_end} :bad
    return-void
    :bad
    const-string v0, "bad-json"
    invoke-static {v0}, Lcom/melodix/music/SettingsDiag;->log(Ljava/lang/String;)V
    return-void
.end method

.method public static logFirstId(Ljava/lang/String;Ljava/lang/String;)V
    .locals 3
    :try_start
    new-instance v0, Lorg/json/JSONArray;
    invoke-direct {v0, p1}, Lorg/json/JSONArray;-><init>(Ljava/lang/String;)V
    const/4 v1, 0x0
    invoke-virtual {v0, v1}, Lorg/json/JSONArray;->optJSONObject(I)Lorg/json/JSONObject;
    move-result-object v0
    if-eqz v0, :none
    const-string v1, "__sfSettingsRequestId"
    const/4 v2, 0x0
    invoke-virtual {v0, v1, v2}, Lorg/json/JSONObject;->optInt(Ljava/lang/String;I)I
    move-result v0
    invoke-static {p0, v0}, Lcom/melodix/music/SettingsDiag;->logInt(Ljava/lang/String;I)V
    :try_end
    .catch Lorg/json/JSONException; {:try_start .. :try_end} :bad
    return-void
    :none
    const-string v0, "no-first-row"
    invoke-static {v0}, Lcom/melodix/music/SettingsDiag;->log(Ljava/lang/String;)V
    return-void
    :bad
    const-string v0, "bad-json"
    invoke-static {v0}, Lcom/melodix/music/SettingsDiag;->log(Ljava/lang/String;)V
    return-void
.end method

.method public static logRender(Ljava/lang/String;Ljava/lang/String;)V
    .locals 2
    const-string v0, "Paramètres"
    invoke-virtual {v0, p0}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v0
    if-eqz v0, :skip
    const-string v0, "render-enter-settings"
    invoke-static {v0, p1}, Lcom/melodix/music/SettingsDiag;->logLen(Ljava/lang/String;Ljava/lang/String;)V
    :skip
    return-void
.end method
