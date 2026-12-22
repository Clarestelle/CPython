# 保留上層 Runtime Manager 可建立的 Chaquopy Adapter 入口。
-keep public class org.clarestelle.cpython.chaquopy.ChaquopyRuntime {
    public <init>(android.content.Context);
    public *;
}
