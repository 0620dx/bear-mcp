package dev.bearmcp.release;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;
import static dev.bearmcp.release.LocalApi.*;

/** The demo sends only to a fixed loopback receiver. No caller-supplied URLs or text. */
final class Robot {
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final int port=port("BEAR_BOT_PORT",18091);

    String send(String channel,String id,String text,boolean simulateFailure) {
        var payload=channel.equals("feishu") ? Map.of("msg_type","text","content",Map.of("text",text))
                : Map.of("msgtype","text","text",Map.of("content",text));
        try {
            var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/"+channel))
                    .header("Content-Type","application/json").header("X-Delivery-ID",id)
                    .header("X-Simulate",simulateFailure?"reject":"normal")
                    .timeout(Duration.ofSeconds(4)).POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(payload))).build();
            var response=client.send(request,HttpResponse.BodyHandlers.ofByteArray());
            if(response.statusCode()!=200) return "UNKNOWN";
            var reply=JSON.readTree(response.body());
            if(reply==null || !reply.path("delivery").asText().equals(id)) return "UNKNOWN";
            var code=reply.path(channel.equals("feishu")?"code":"errcode");
            if(!code.isInt()) return "UNKNOWN";
            return code.intValue()==0?"SENT":"REJECTED";
        } catch(InterruptedException stop) {
            Thread.currentThread().interrupt();
        } catch(IOException offline) {
            // An unobserved acknowledgement is not proof that the recipient did not receive the message.
        }
        return "UNKNOWN";
    }
}
