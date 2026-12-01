package edu.ustc.classroom.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import javax.net.ssl.SSLPeerUnverifiedException;
import org.junit.Test;

public class ClientFailureTest {
    @Test public void transportFailuresHaveActionableMessages() {
        assertEquals("连接超时，请检查网络后重试。", ClientFailure.message(new SocketTimeoutException()));
        assertEquals("连接超时，请检查网络后重试。", ClientFailure.message(new IOException("timeout")));
        assertEquals("暂时无法连接服务器，请检查网络后重试。",
                ClientFailure.message(new UnknownHostException("private-host.invalid")));
    }

    @Test public void certificateDiagnosticsAreNotPresentedAsAccountErrors() {
        String shown = ClientFailure.message(new SSLPeerUnverifiedException(
                "Hostname service.invalid not verified: certificate: sha1/fixture"));
        assertEquals("服务器身份校验失败，请联系维护者检查服务地址和证书。", shown);
        assertFalse(shown.contains("sha1"));
        assertFalse(shown.contains("service.invalid"));
    }

    @Test public void businessErrorsRemainReadableAndBounded() {
        assertEquals("当前密码错误，请重新输入", ClientFailure.message(new IOException("当前密码错误，请重新输入")));
        assertEquals("请求失败，请稍后重试。", ClientFailure.message(new IOException()));
        assertEquals(201, ClientFailure.message(new IOException("x".repeat(201))).length());
    }

    @Test public void httpFailuresHideWireFormatAndKeepAuthenticationAsGeneralReminder() {
        assertEquals("账号或密码不正确，请再试一次。", ClientFailure.httpMessage(401, "{\"message\":\"账号或密码错误\"}"));
        assertEquals("密码长度不符合要求，请重新输入。", ClientFailure.httpMessage(400, "UTF-8编码不超过72字节"));
        assertEquals("操作未完成，请检查输入后重试。", ClientFailure.httpMessage(400, "{\"message\":null}"));
        assertEquals("当前账号暂不能进行此操作。", ClientFailure.httpMessage(403, null));
        assertEquals("操作有些频繁，请稍后再试。", ClientFailure.httpMessage(429, "internal limiter"));
        assertEquals("服务暂时忙，请稍后再试。", ClientFailure.httpMessage(502, "<html>bad gateway</html>"));
        assertEquals("邀请码不正确", ClientFailure.httpMessage(403, "邀请码不正确"));
    }
}
