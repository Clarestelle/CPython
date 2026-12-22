# JNI 使用固定的類別／方法名稱解析 native symbols，不可被 R8 改名或移除。
-keep class org.clarestelle.cpython.official.OfficialCpythonNative { *; }

# 保留 Official CPython Runtime Adapter，供上層 Runtime Manager／宿主 App 動態整合。
-keep public class org.clarestelle.cpython.official.OfficialCpythonRuntime {
    public <init>(android.content.Context);
    public *;
}

# 通用 JNI 保護：保留具有 native methods 的類別名稱與 native method 名稱。
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
