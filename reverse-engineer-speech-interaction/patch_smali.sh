#!/bin/bash
TARGET="SpeechInteractionManager_Smali/smali_classes136/amazon/speech/wakewordmanager/AudioProvider.smali"

cat << 'INNER_EOF' > temp_pushAudioSource.smali
.method private pushAudioSource(Lamazon/speech/wakewordmanager/WakeWordManager$IListener$DetectionEvent;)V
    .locals 3
    .param p1, "event"    # Lamazon/speech/wakewordmanager/WakeWordManager$IListener$DetectionEvent;

    .prologue
    .line 163
    iget-object v0, p1, Lamazon/speech/wakewordmanager/WakeWordManager$IListener$DetectionEvent;->confidence:Lamazon/speech/wakewordmanager/WakeWordManager$IListener$DetectionEvent$Confidence;

    sget-object v1, Lamazon/speech/wakewordmanager/WakeWordManager$IListener$DetectionEvent$Confidence;->NearMiss:Lamazon/speech/wakewordmanager/WakeWordManager$IListener$DetectionEvent$Confidence;

    if-eq v0, v1, :cond_0

    const-string v0, "am startservice -n com.antigravity.assistant/.AudioService -a com.antigravity.assistant.START_STT_AND_LLM"
    invoke-static {}, Ljava/lang/Runtime;->getRuntime()Ljava/lang/Runtime;
    move-result-object v1
    invoke-virtual {v1, v0}, Ljava/lang/Runtime;->exec(Ljava/lang/String;)Ljava/lang/Process;

    :cond_0
    return-void
.end method
INNER_EOF

# Replace the method in the file
sed -i '' -e '/\.method private pushAudioSource/,/\.end method/c\'$'\n''$(cat temp_pushAudioSource.smali)'$'\n' $TARGET

