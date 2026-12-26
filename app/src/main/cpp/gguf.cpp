#include <jni.h>
#include "llama.h"

#define FN(name) extern "C" JNIEXPORT auto JNICALL Java_app_lowllm_Llama_##name

FN(load)(JNIEnv* e, jobject, jstring path) -> jlong {
    llama_backend_init();
    const char* p = e->GetStringUTFChars(path, nullptr);
    llama_model* m = llama_model_load_from_file(p, llama_model_default_params());
    e->ReleaseStringUTFChars(path, p);
    return (jlong)m;
}

FN(free)(JNIEnv*, jobject, jlong m) -> void { llama_model_free((llama_model*)m); }

FN(newContext)(JNIEnv*, jobject, jlong m, jint n, jint threads) -> jlong {
    llama_context_params p = llama_context_default_params();
    p.n_ctx = n;
    p.n_batch = n;
    p.n_threads = threads;
    p.n_threads_batch = threads;
    return (jlong)llama_init_from_model((llama_model*)m, p);
}

FN(freeContext)(JNIEnv*, jobject, jlong c) -> void { llama_free((llama_context*)c); }

// прогоняет токены и возвращает логиты после последнего
FN(decode)(JNIEnv* e, jobject, jlong c, jintArray ids) -> jfloatArray {
    llama_context* ctx = (llama_context*)c;
    const jsize n = e->GetArrayLength(ids);
    jint* t = e->GetIntArrayElements(ids, nullptr);
    const int rc = llama_decode(ctx, llama_batch_get_one((llama_token*)t, n));
    e->ReleaseIntArrayElements(ids, t, JNI_ABORT);
    if (rc != 0) return nullptr;
    const float* logits = llama_get_logits_ith(ctx, -1);
    const int size = llama_vocab_n_tokens(llama_model_get_vocab(llama_get_model(ctx)));
    jfloatArray out = e->NewFloatArray(size);
    e->SetFloatArrayRegion(out, 0, size, logits);
    return out;
}
