#include <dlfcn.h>
#include <jni.h>
#include <malloc.h>
#include <stdio.h>
#include <stdlib.h>

typedef jint (*CreateJavaVM)(JavaVM **, void **, void *);

int main(int argc, char **argv) {
    if (argc != 6) {
        fprintf(stderr, "Usage: launcher java-home classpath heap-option agent-option port\n");
        return 1;
    }
    // HotSpot uses tagged pointers internally. Keep this setting confined to the bridge process.
    mallopt(M_BIONIC_SET_HEAP_TAGGING_LEVEL, M_HEAP_TAGGING_LEVEL_NONE);
    char *library = NULL;
    char *home = NULL;
    char *classpath = NULL;
    char *temp = NULL;
    const char *tempdir = getenv("TMPDIR");
    if (!tempdir || asprintf(&temp, "-Djava.io.tmpdir=%s", tempdir) < 0 ||
        asprintf(&library, "%s/lib/server/libjvm.so", argv[1]) < 0 ||
        asprintf(&home, "-Djava.home=%s", argv[1]) < 0 ||
        asprintf(&classpath, "-Djava.class.path=%s", argv[2]) < 0) {
        return 1;
    }
    void *jvm = dlopen(library, RTLD_NOW | RTLD_GLOBAL);
    if (!jvm) {
        fprintf(stderr, "Quest Helper JVM: %s\n", dlerror());
        return 1;
    }
    CreateJavaVM create = (CreateJavaVM)dlsym(jvm, "JNI_CreateJavaVM");
    if (!create) {
        fprintf(stderr, "Quest Helper JVM entry point: %s\n", dlerror());
        return 1;
    }
    JavaVMOption options[] = {
        {home, NULL}, {classpath, NULL}, {argv[3], NULL}, {argv[4], NULL}, {temp, NULL},
        {"-Djava.awt.headless=true", NULL}, {"-XX:ActiveProcessorCount=2", NULL},
    };
    JavaVMInitArgs init = {
        .version = JNI_VERSION_1_6,
        .nOptions = sizeof(options) / sizeof(options[0]),
        .options = options,
        .ignoreUnrecognized = JNI_FALSE,
    };
    JavaVM *vm;
    JNIEnv *env;
    if (create(&vm, (void **)&env, &init) != JNI_OK) {
        fprintf(stderr, "Could not initialize the Quest Helper JVM.\n");
        return 1;
    }

    jclass bridge = (*env)->FindClass(env, "local/questbridge/BridgeServer");
    jclass string = (*env)->FindClass(env, "java/lang/String");
    jmethodID main = bridge ? (*env)->GetStaticMethodID(env, bridge, "main", "([Ljava/lang/String;)V") : NULL;
    jstring port = main ? (*env)->NewStringUTF(env, argv[5]) : NULL;
    jobjectArray arguments = port && string ? (*env)->NewObjectArray(env, 1, string, port) : NULL;
    if (main && arguments) (*env)->CallStaticVoidMethod(env, bridge, main, arguments);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionDescribe(env);
        return 1;
    }
    if (!arguments) return 1;
    return (*vm)->DestroyJavaVM(vm) == JNI_OK ? 0 : 1;
}
