// Puente JNI con llama.cpp: un modelo de lenguaje pequeño que reescribe el dictado según el modo elegido.
#include <jni.h>
#include <android/log.h>

#include <atomic>
#include <string>
#include <vector>

#include "llama.h"

#define ETIQUETA "DictadoIA"

namespace {

struct Ia {
    llama_model *modelo = nullptr;
    llama_context *ctx = nullptr;
    llama_sampler *muestreo = nullptr;
    llama_batch_ext *lote = nullptr;
    const llama_vocab *vocab = nullptr;
    std::atomic<bool> cancelar{false};
};

void registro(enum ggml_log_level nivel, const char *texto, void *) {
    if (nivel >= GGML_LOG_LEVEL_ERROR) __android_log_print(ANDROID_LOG_ERROR, ETIQUETA, "%s", texto);
}

bool abortar(void *datos) {
    return static_cast<Ia *>(datos)->cancelar.load();
}

jstring cadena(JNIEnv *env, const std::string &s) {
    // Se construye desde bytes UTF-8 para admitir cualquier carácter (NewStringUTF espera "modified UTF-8").
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(s.size()));
    env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(s.size()), reinterpret_cast<const jbyte *>(s.data()));
    jclass claseString = env->FindClass("java/lang/String");
    jmethodID constructor = env->GetMethodID(claseString, "<init>", "([BLjava/lang/String;)V");
    jstring utf8 = env->NewStringUTF("UTF-8");
    auto r = static_cast<jstring>(env->NewObject(claseString, constructor, bytes, utf8));
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(utf8);
    env->DeleteLocalRef(claseString);
    return r;
}

std::string texto(JNIEnv *env, jstring s) {
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string r(c);
    env->ReleaseStringUTFChars(s, c);
    return r;
}

// Llena el lote con fichas en posiciones consecutivas; sólo se piden logits de la última.
void llenarLote(llama_batch_ext *lote, const llama_token *fichas, int32_t n, llama_pos desde) {
    llama_batch_ext_clear(lote);
    for (int32_t i = 0; i < n; ++i) {
        const int32_t idx = llama_batch_ext_add_token(lote, 0, fichas[i]);
        const llama_pos pos = desde + i;
        llama_batch_ext_set_pos(lote, idx, &pos);
    }
    llama_batch_ext_set_output_logits(lote, n - 1, true);
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_app_dictado_ia_IANativa_cargar(JNIEnv *env, jobject, jstring ruta, jint hilos, jint nCtx) {
    llama_log_set(registro, nullptr);
    llama_backend_init();

    auto *ia = new Ia();
    llama_model_params pm = llama_model_default_params();
    pm.n_gpu_layers = 0;
    ia->modelo = llama_model_load_from_file(texto(env, ruta).c_str(), pm);
    if (!ia->modelo) {
        delete ia;
        return 0;
    }
    ia->vocab = llama_model_get_vocab(ia->modelo);

    llama_context_params pc = llama_context_default_params();
    pc.n_ctx = nCtx;
    pc.n_batch = nCtx;
    pc.n_threads = hilos;
    pc.n_threads_batch = hilos;
    pc.abort_callback = abortar;
    pc.abort_callback_data = ia;
    ia->ctx = llama_init_from_model(ia->modelo, pc);
    if (!ia->ctx) {
        llama_model_free(ia->modelo);
        delete ia;
        return 0;
    }

    // Decodificación codiciosa con una penalización suave a las repeticiones:
    // para reescribir un dictado no se quiere creatividad, sino fidelidad.
    ia->muestreo = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(ia->muestreo,
                            llama_sampler_init_penalties(llama_vocab_n_tokens(ia->vocab), 64, 1.1f, 0.0f, 0.0f));
    llama_sampler_chain_add(ia->muestreo, llama_sampler_init_greedy());

    ia->lote = llama_batch_ext_init(ia->ctx);
    return reinterpret_cast<jlong>(ia);
}

extern "C" JNIEXPORT void JNICALL
Java_app_dictado_ia_IANativa_liberar(JNIEnv *, jobject, jlong ptr) {
    auto *ia = reinterpret_cast<Ia *>(ptr);
    if (!ia) return;
    if (ia->lote) llama_batch_ext_free(ia->lote);
    if (ia->muestreo) llama_sampler_free(ia->muestreo);
    if (ia->ctx) llama_free(ia->ctx);
    if (ia->modelo) llama_model_free(ia->modelo);
    delete ia;
}

extern "C" JNIEXPORT void JNICALL
Java_app_dictado_ia_IANativa_cancelar(JNIEnv *, jobject, jlong ptr) {
    auto *ia = reinterpret_cast<Ia *>(ptr);
    if (ia) ia->cancelar.store(true);
}

/** Devuelve el texto generado; cadena vacía si falló, se canceló o el prompt no cabe. */
extern "C" JNIEXPORT jstring JNICALL
Java_app_dictado_ia_IANativa_generar(JNIEnv *env, jobject, jlong ptr, jstring sistema, jstring usuario, jint maxFichas) {
    auto *ia = reinterpret_cast<Ia *>(ptr);
    if (!ia) return cadena(env, "");
    ia->cancelar.store(false);

    const std::string sis = texto(env, sistema);
    const std::string usu = texto(env, usuario);
    std::vector<llama_chat_message> mensajes = {{"system", sis.c_str()}, {"user", usu.c_str()}};

    const char *plantilla = llama_model_chat_template(ia->modelo, nullptr);
    std::vector<char> formateado(sis.size() + usu.size() + 1024);
    int n = llama_chat_apply_template(plantilla, mensajes.data(), mensajes.size(), true,
                                      formateado.data(), static_cast<int32_t>(formateado.size()));
    if (n > static_cast<int>(formateado.size())) {
        formateado.resize(n);
        n = llama_chat_apply_template(plantilla, mensajes.data(), mensajes.size(), true,
                                      formateado.data(), static_cast<int32_t>(formateado.size()));
    }
    if (n < 0) {
        __android_log_print(ANDROID_LOG_ERROR, ETIQUETA, "No se pudo aplicar la plantilla de chat");
        return cadena(env, "");
    }
    const std::string prompt(formateado.begin(), formateado.begin() + n);

    const int nPrompt = -llama_tokenize(ia->vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), nullptr, 0, true, true);
    std::vector<llama_token> fichas(nPrompt);
    if (llama_tokenize(ia->vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), fichas.data(), nPrompt, true, true) < 0) {
        return cadena(env, "");
    }
    const int nCtx = static_cast<int>(llama_n_ctx(ia->ctx));
    if (nPrompt + maxFichas > nCtx) {
        __android_log_print(ANDROID_LOG_WARN, ETIQUETA, "El dictado es demasiado largo (%d fichas)", nPrompt);
        return cadena(env, "");
    }

    llama_memory_clear(llama_get_memory(ia->ctx), true);
    llama_sampler_reset(ia->muestreo);

    std::string salida;
    const llama_token *siguientes = fichas.data();
    int32_t nSiguientes = nPrompt;
    llama_pos posicion = 0;
    llama_token ficha;
    for (int generadas = 0; generadas < maxFichas; ++generadas) {
        if (ia->cancelar.load()) return cadena(env, "");
        llenarLote(ia->lote, siguientes, nSiguientes, posicion);
        if (llama_process(ia->ctx, LLAMA_PROCESS_TYPE_DECODE, ia->lote) != 0) {
            return cadena(env, "");
        }
        posicion += nSiguientes;
        ficha = llama_sampler_sample(ia->muestreo, ia->ctx, -1);
        if (llama_vocab_is_eog(ia->vocab, ficha)) break;
        char trozo[256];
        const int len = llama_token_to_piece(ia->vocab, ficha, trozo, sizeof(trozo), 0, false);
        if (len > 0) salida.append(trozo, len);
        siguientes = &ficha;
        nSiguientes = 1;
    }
    return cadena(env, salida);
}
