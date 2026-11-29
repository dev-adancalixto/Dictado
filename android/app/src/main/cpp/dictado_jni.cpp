// Puente JNI entre la app y whisper.cpp: carga el modelo y transcribe audio PCM de 16 kHz.
#include <jni.h>
#include <android/log.h>

#include <string>

#include "whisper.h"

#define ETIQUETA "DictadoNativo"

static void registro(enum ggml_log_level nivel, const char *texto, void *) {
    if (nivel >= GGML_LOG_LEVEL_WARN) {
        __android_log_print(ANDROID_LOG_WARN, ETIQUETA, "%s", texto);
    }
}

extern "C" JNIEXPORT jlong JNICALL
Java_app_dictado_motor_WhisperNativo_cargar(JNIEnv *env, jobject, jstring ruta) {
    whisper_log_set(registro, nullptr);
    const char *ruta_c = env->GetStringUTFChars(ruta, nullptr);
    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    params.flash_attn = true;
    whisper_context *ctx = whisper_init_from_file_with_params(ruta_c, params);
    env->ReleaseStringUTFChars(ruta, ruta_c);
    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT void JNICALL
Java_app_dictado_motor_WhisperNativo_liberar(JNIEnv *, jobject, jlong ptr) {
    if (ptr != 0) whisper_free(reinterpret_cast<whisper_context *>(ptr));
}

extern "C" JNIEXPORT jstring JNICALL
Java_app_dictado_motor_WhisperNativo_transcribir(
        JNIEnv *env, jobject, jlong ptr, jfloatArray audio, jstring idioma, jstring indicacion, jint hilos,
        jboolean traducir) {
    auto *ctx = reinterpret_cast<whisper_context *>(ptr);
    if (ctx == nullptr) return env->NewStringUTF("");

    const char *idioma_c = env->GetStringUTFChars(idioma, nullptr);
    const char *indicacion_c = env->GetStringUTFChars(indicacion, nullptr);
    jfloat *muestras = env->GetFloatArrayElements(audio, nullptr);
    const jsize n = env->GetArrayLength(audio);

    whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    p.n_threads = hilos;
    p.language = idioma_c;
    p.detect_language = false;
    p.translate = traducir == JNI_TRUE;   // traduce al inglés directamente desde la voz
    p.no_context = true;          // el contexto se pasa explícitamente como indicación
    p.no_timestamps = true;
    p.single_segment = false;
    p.print_progress = false;
    p.print_realtime = false;
    p.print_special = false;
    p.print_timestamps = false;
    p.suppress_blank = true;
    p.suppress_nst = true;        // evita "[Música]", "(risas)", etc.
    p.temperature = 0.0f;
    p.temperature_inc = 0.2f;     // reintenta con más temperatura si la salida se repite
    p.initial_prompt = indicacion_c[0] != '\0' ? indicacion_c : nullptr;

    std::string resultado;
    if (whisper_full(ctx, p, muestras, n) == 0) {
        const int segmentos = whisper_full_n_segments(ctx);
        for (int i = 0; i < segmentos; ++i) {
            resultado += whisper_full_get_segment_text(ctx, i);
        }
    } else {
        __android_log_print(ANDROID_LOG_ERROR, ETIQUETA, "whisper_full falló");
    }

    env->ReleaseFloatArrayElements(audio, muestras, JNI_ABORT);
    env->ReleaseStringUTFChars(idioma, idioma_c);
    env->ReleaseStringUTFChars(indicacion, indicacion_c);

    // NewStringUTF espera "modified UTF-8"; se construye desde bytes para admitir cualquier carácter.
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(resultado.size()));
    env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(resultado.size()),
                            reinterpret_cast<const jbyte *>(resultado.data()));
    jclass claseString = env->FindClass("java/lang/String");
    jmethodID constructor = env->GetMethodID(claseString, "<init>", "([BLjava/lang/String;)V");
    jstring utf8 = env->NewStringUTF("UTF-8");
    auto texto = static_cast<jstring>(env->NewObject(claseString, constructor, bytes, utf8));
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(utf8);
    env->DeleteLocalRef(claseString);
    return texto;
}

extern "C" JNIEXPORT jstring JNICALL
Java_app_dictado_motor_WhisperNativo_infoSistema(JNIEnv *env, jobject) {
    return env->NewStringUTF(whisper_print_system_info());
}
