# JavaSteam

Recompa signs in to Steam, reads the player's library and downloads the files of the games they
own with [JavaSteam](https://github.com/Longi94/JavaSteam) (`in.dragonbra:javasteam`, MIT, see
`LICENSE`). It brings, among others, Protocol Buffers (BSD-3-Clause), Ktor and Apache Commons
Lang (Apache-2.0) and OkHttp (Apache-2.0).

JavaSteam's encryption uses the [Bouncy Castle](https://www.bouncycastle.org/) provider
(`org.bouncycastle:bcprov-jdk18on`, Bouncy Castle License, an MIT licence: see
https://www.bouncycastle.org/about/license/).

Steam's depot chunks are unpacked with [XZ for Java](https://tukaani.org/xz/java.html)
(`org.tukaani:xz`, 0BSD) and [zstd-jni](https://github.com/luben/zstd-jni)
(`com.github.luben:zstd-jni`, BSD-2-Clause).
