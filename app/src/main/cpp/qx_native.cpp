#include <jni.h>
#include <string>
#include <cstdio>
#include <cstring>
#include <cctype>

namespace {

// XOR-obfuscated "https://qx9v-core.the-smart-chart.com" (key 0x5A) — never stored as plaintext string
constexpr unsigned char ENC_URL[] = {
    0x32, 0x2e, 0x2e, 0x2a, 0x29, 0x60, 0x75, 0x75,
    0x2b, 0x22, 0x63, 0x2c, 0x77, 0x39, 0x35, 0x28,
    0x3f, 0x74, 0x2e, 0x32, 0x3f, 0x77, 0x29, 0x37,
    0x3b, 0x28, 0x2e, 0x77, 0x39, 0x32, 0x3b, 0x28,
    0x2e, 0x74, 0x39, 0x35, 0x37
};

// XOR-obfuscated "QX_ANDROID_ID|" (key 0x37)
constexpr unsigned char ENC_SALT[] = {
    0x66, 0x6f, 0x68, 0x76, 0x79, 0x73, 0x65, 0x78,
    0x7e, 0x73, 0x68, 0x7e, 0x73, 0x4b
};

std::string decodeXor(const unsigned char* buf, size_t len, unsigned char key) {
    std::string out;
    out.reserve(len);
    for (size_t i = 0; i < len; ++i) {
        out.push_back(static_cast<char>(buf[i] ^ key));
    }
    return out;
}

bool isTracerAttached() {
    FILE* f = std::fopen("/proc/self/status", "r");
    if (!f) return false;
    char line[256];
    bool traced = false;
    while (std::fgets(line, sizeof(line), f)) {
        if (std::strncmp(line, "TracerPid:", 10) == 0) {
            int pid = 0;
            if (std::sscanf(line + 10, "%d", &pid) == 1 && pid != 0) {
                traced = true;
            }
            break;
        }
    }
    std::fclose(f);
    return traced;
}

bool verifyCertMatch(const char* actualHex) {
#ifdef QX_EXPECTED_CERT
    if (!actualHex) return false;
    std::string expected(QX_EXPECTED_CERT);
    std::string actual(actualHex);
    if (expected.empty() || expected.size() != actual.size()) return false;
    unsigned char diff = 0;
    for (size_t i = 0; i < expected.size(); ++i) {
        diff |= static_cast<unsigned char>(std::toupper(static_cast<unsigned char>(expected[i])) ^
                                           std::toupper(static_cast<unsigned char>(actual[i])));
    }
    return diff == 0;
#else
    return actualHex != nullptr && std::strlen(actualHex) == 64;
#endif
}

} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_quantumxpro_app_MainActivity_nativeGetTargetUrl(
        JNIEnv* env,
        jobject /* thiz */,
        jstring certSha256) {
    if (isTracerAttached()) {
        return env->NewStringUTF("");
    }
    const char* certChars = certSha256 ? env->GetStringUTFChars(certSha256, nullptr) : nullptr;
    bool ok = verifyCertMatch(certChars);
    if (certChars) env->ReleaseStringUTFChars(certSha256, certChars);
    if (!ok) {
        return env->NewStringUTF("");
    }
    std::string url = decodeXor(ENC_URL, sizeof(ENC_URL), 0x5A);
    return env->NewStringUTF(url.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_quantumxpro_app_MainActivity_nativeGetSalt(
        JNIEnv* env,
        jobject /* thiz */) {
    if (isTracerAttached()) {
        return env->NewStringUTF("");
    }
    std::string salt = decodeXor(ENC_SALT, sizeof(ENC_SALT), 0x37);
    return env->NewStringUTF(salt.c_str());
}
