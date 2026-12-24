package com.bikesys.bikemgmtsys.config;

import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.Resource;
import org.springframework.util.StringUtils;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.io.InputStream;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Collection;

/**
 * MQTT over TLS 的证书加载工具
 * <p>
 * <b>为什么需要这个类</b>：EMQX Cloud 提供的是一份 <b>PEM 格式</b>的 CA 证书文件，
 * 而 Java 的 TLS 栈要求把信任证书放进 {@link KeyStore} 再交给
 * {@link TrustManagerFactory}。这个「PEM → SSLSocketFactory」的转换是实际部署时
 * 最容易卡住的一步（典型症状：{@code PKIX path building failed} 或
 * {@code unable to find valid certification path}），因此单独抽出来，便于明确报错。
 * <p>
 * <b>关于「跳过证书校验」</b>：提供了 {@code insecure} 模式，仅供本机用自签证书调试。
 * 开启后连接仍被加密，但<b>不再验证对端身份</b>，因此无法防御中间人攻击 ——
 * 一旦在生产环境开启，等于把 MQTT 密码与全部遥测数据暴露给任何能劫持流量的人。
 * 该模式在启用时会打印醒目警告。
 */
public final class IotTlsSupport {

    /** classpath 资源前缀，用于从 jar 内读取证书（如 classpath:certs/emqx-ca.crt） */
    private static final String CLASSPATH_PREFIX = "classpath:";

    private IotTlsSupport() {
        // 工具类，禁止实例化
    }

    /**
     * 构建用于 Paho 的 SSLSocketFactory
     * <p>
     * 三种情形：
     * <ol>
     *   <li>{@code insecure=true} → 信任所有证书（仅本机调试，启用时打印警告）</li>
     *   <li>指定了 CA 证书 → 用它作为唯一信任源（推荐，生产用法）</li>
     *   <li>未指定 CA 证书 → 回落到 JVM 默认信任库</li>
     * </ol>
     * 第 3 种情形对公有云 broker 通常会失败（JVM 默认信任库不含 EMQX 的自签 CA），
     * 因此调用方在未配置证书时应记录提示，而不是静默失败。
     *
     * @param caCertLocation CA 证书位置，支持 {@code classpath:certs/xxx.crt} 或绝对/相对路径；
     *                       为空则使用 JVM 默认信任库
     * @param insecure       是否跳过证书校验
     * @return SSLSocketFactory
     * @throws Exception 证书读取或 TLS 上下文初始化失败
     */
    public static SSLSocketFactory createSocketFactory(String caCertLocation, boolean insecure)
            throws Exception {
        if (insecure) {
            return createTrustAllFactory();
        }

        SSLContext context = SSLContext.getInstance("TLS");
        if (!StringUtils.hasText(caCertLocation)) {
            // 未配置 CA：用 JVM 默认信任库。公有云的 broker 一般不在其中，
            // 连接会失败并提示「无法建立到服务器的可信连接」，这是预期行为。
            context.init(null, null, new SecureRandom());
            return context.getSocketFactory();
        }

        X509Certificate[] certificates = loadPemCertificates(caCertLocation);
        if (certificates.length == 0) {
            throw new IllegalStateException(
                    "CA 证书文件里没有解析到任何证书：" + caCertLocation
                            + "（请确认下载的是 EMQX 部署概览页提供的 CA 证书文件，且格式为 PEM）");
        }

        KeyStore keyStore = KeyStore.getInstance(KeyStore.getDefaultType());
        // 传 null 表示创建一个空的 KeyStore（只放信任证书，不放私钥）
        keyStore.load(null, null);
        for (int i = 0; i < certificates.length; i++) {
            keyStore.setCertificateEntry("iot-ca-" + i, certificates[i]);
        }

        TrustManagerFactory trustManagerFactory =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagerFactory.init(keyStore);

        context.init(null, trustManagerFactory.getTrustManagers(), new SecureRandom());
        return context.getSocketFactory();
    }

    /**
     * 从 PEM 文件解析全部证书
     * <p>
     * 用 {@link CertificateFactory#generateCertificates(InputStream)} 而不是手工
     * 按 {@code -----BEGIN CERTIFICATE-----} 切分：它能正确处理<b>证书链</b>
     * （一个文件里多张证书）以及 base64 折行、头尾空格等各种格式差异。
     * <p>
     * 证书链的情形值得说明：EMQX 提供的是「叶子证书 + 中间 CA」的链文件时，
     * 把整条链都放进信任库虽然能用，但严格来说只需信任根证书。
     * 这里选择「提供什么就信任什么」，因为由用户提供的文件决定，
     * 且这些证书是 EMQX 官方签发的，把整条链放入不会引入额外风险。
     *
     * @param location 证书位置
     * @return 证书数组（可能为空数组）
     * @throws Exception 文件不存在或格式非法
     */
    public static X509Certificate[] loadPemCertificates(String location) throws Exception {
        Resource resource = resolveResource(location);
        if (!resource.exists()) {
            throw new IllegalStateException(
                    "找不到 CA 证书文件：" + location
                            + "（classpath: 形式需放在 src/main/resources 下；"
                            + "否则请填写绝对路径）");
        }

        try (InputStream in = resource.getInputStream()) {
            CertificateFactory factory = CertificateFactory.getInstance("X.509");
            Collection<? extends java.security.cert.Certificate> parsed =
                    factory.generateCertificates(in);
            if (parsed.isEmpty()) {
                return new X509Certificate[0];
            }
            X509Certificate[] result = new X509Certificate[parsed.size()];
            int index = 0;
            for (java.security.cert.Certificate cert : parsed) {
                if (!(cert instanceof X509Certificate)) {
                    throw new CertificateException(
                            "证书文件里含有非 X.509 证书，无法用于 TLS：" + location);
                }
                result[index++] = (X509Certificate) cert;
            }
            return result;
        }
    }

    /**
     * 解析证书位置为 Spring Resource
     * <p>
     * 支持 {@code classpath:} 前缀（放在 resources 下随 jar 打包，推荐做法）、
     * 以及普通的绝对/相对文件路径（便于不重新打包就更换证书）。
     *
     * @param location 证书位置
     * @return 资源对象
     */
    private static Resource resolveResource(String location) {
        DefaultResourceLoader loader = new DefaultResourceLoader();
        if (location.startsWith(CLASSPATH_PREFIX)) {
            return loader.getResource(location);
        }
        // 未带前缀时按文件路径处理；file: 前缀同样被 ResourceLoader 支持
        return loader.getResource("file:" + location);
    }

    /**
     * 构建「信任所有证书」的 SSLSocketFactory（仅供本机调试）
     * <p>
     * <b>⚠️ 安全警告</b>：不做任何身份验证，中间人可完全读取/篡改通信内容。
     * 仅当用自签证书在 localhost 上跑桩 broker 做链路验证时才使用。
     *
     * @return 信任一切的 SSLSocketFactory
     * @throws Exception TLS 上下文初始化失败
     */
    private static SSLSocketFactory createTrustAllFactory() throws Exception {
        TrustManager[] trustAll = new TrustManager[]{
                new X509TrustManager() {
                    @Override
                    public void checkClientTrusted(X509Certificate[] chain, String authType) {
                        // 有意留空：不校验对端
                    }

                    @Override
                    public void checkServerTrusted(X509Certificate[] chain, String authType) {
                        // 有意留空：不校验对端
                    }

                    @Override
                    public X509Certificate[] getAcceptedIssuers() {
                        return new X509Certificate[0];
                    }
                }
        };
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, trustAll, new SecureRandom());
        return context.getSocketFactory();
    }
}
