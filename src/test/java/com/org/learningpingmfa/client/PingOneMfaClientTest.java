package com.org.learningpingmfa.client;

import com.org.learningpingmfa.dto.DeviceAuthenticationResponse;
import com.org.learningpingmfa.dto.DeviceType;
import com.org.learningpingmfa.dto.OtpCheckRequest;
import com.org.learningpingmfa.dto.RegisterDeviceRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Pins the wire contract of the PingOne device-authentication calls — PingOne picks the action
 * from the media type, so a wrong method or Content-Type is a runtime failure no unit test of the
 * controller would notice.
 */
class PingOneMfaClientTest {

    private static final String AUTH = "https://auth.pingone.test/env-1";

    private static final String API = "https://api.pingone.test/environments/env-1";

    private MockRestServiceServer server;
    private MockRestServiceServer apiServer;
    private PingOneMfaClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder authBuilder = RestClient.builder().baseUrl(AUTH);
        server = MockRestServiceServer.bindTo(authBuilder).build();
        RestClient.Builder apiBuilder = RestClient.builder().baseUrl(API);
        apiServer = MockRestServiceServer.bindTo(apiBuilder).build();
        client = new PingOneMfaClient(authBuilder.build(), apiBuilder.build());
    }

    @Test
    void registerDevice_sendsThePhoneNumberForSms() {
        apiServer.expect(requestTo(API + "/users/user-1/devices"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"type\":\"SMS\",\"phone\":\"+15125550000\"}", JsonCompareMode.STRICT))
                .andRespond(withSuccess("{\"id\":\"d-1\",\"type\":\"SMS\",\"status\":\"ACTIVE\"}", MediaType.APPLICATION_JSON));

        var device = client.registerDevice("user-1", new RegisterDeviceRequest(DeviceType.SMS, "+15125550000", null));

        assertThat(device.id()).isEqualTo("d-1");
        apiServer.verify();
    }

    @Test
    void listDevices_ignoresTheFieldsOfPingOnesPageThatWeDoNotUse() {
        apiServer.expect(requestTo(API + "/users/user-1/devices"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"_links": {"self": {"href": "https://example.test"}}, "count": 1, "size": 1,
                         "_embedded": {"devices": [{"id": "d-1", "type": "EMAIL", "status": "ACTIVE", "createdAt": "2026-01-01"}]}}
                        """, MediaType.APPLICATION_JSON));

        assertThat(client.listDevices("user-1")).extracting("id").containsExactly("d-1");
    }

    @Test
    void initiateDeviceAuthentication_postsUserReferenceAsJson() {
        server.expect(requestTo(AUTH + "/deviceAuthentications"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("{\"user\":{\"id\":\"user-1\"}}"))
                .andRespond(withSuccess("{\"id\":\"da-1\",\"status\":\"OTP_REQUIRED\"}", MediaType.APPLICATION_JSON));

        DeviceAuthenticationResponse response = client.initiateDeviceAuthentication("user-1");

        assertThat(response.status()).isEqualTo("OTP_REQUIRED");
        server.verify();
    }

    @Test
    void checkOtp_postsWithOtpCheckMediaType() {
        server.expect(requestTo(AUTH + "/deviceAuthentications/da-1"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType("application/vnd.pingidentity.otp.check+json"))
                .andExpect(content().json("{\"otp\":\"555555\"}"))
                .andRespond(withSuccess("{\"id\":\"da-1\",\"status\":\"COMPLETED\"}", MediaType.APPLICATION_JSON));

        DeviceAuthenticationResponse response = client.checkOtp("da-1", new OtpCheckRequest("555555"));

        assertThat(response.status()).isEqualTo("COMPLETED");
        server.verify();
    }

    @Test
    void idsStayInsideTheirPathSegment() {
        // A crafted id must not walk to another PingOne endpoint with the worker token: RestClient encodes
        // URI variables strictly (EncodingMode.TEMPLATE_AND_VALUES), so "/" becomes %2F.
        server.expect(requestTo(AUTH + "/deviceAuthentications/..%2F..%2Fusers"))
                .andRespond(withSuccess("{\"id\":\"x\",\"status\":\"FAILED\"}", MediaType.APPLICATION_JSON));

        client.checkOtp("../../users", new OtpCheckRequest("555555"));

        server.verify();
    }
}
