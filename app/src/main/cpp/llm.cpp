#include <jni.h>
// y[r] = W[from + r] . x
extern "C" JNIEXPORT void JNICALL Java_app_lowllm_Native_matvec(
    JNIEnv* e, jobject, jobject buf, jint off, jint from, jint rows, jint cols,
    jfloatArray xa, jint xo, jfloatArray ya, jint yo) {
    const float* w = (const float*)e->GetDirectBufferAddress(buf) + off + (long)from * cols;
    float* x = (float*)e->GetPrimitiveArrayCritical(xa, nullptr);
    float* y = (float*)e->GetPrimitiveArrayCritical(ya, nullptr);
    for (int r = 0; r < rows; r++, w += cols) {
        float s = 0;
        for (int c = 0; c < cols; c++) s += w[c] * x[xo + c];
        y[yo + r] = s;
    }
    e->ReleasePrimitiveArrayCritical(ya, y, 0);
    e->ReleasePrimitiveArrayCritical(xa, x, JNI_ABORT);
}
