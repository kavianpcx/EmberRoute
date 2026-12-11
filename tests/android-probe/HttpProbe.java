package app.emberroute.qaprobe;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

public final class HttpProbe extends Instrumentation {
    private Bundle args;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        args = arguments;
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        int outcome = Activity.RESULT_CANCELED;
        try {
            int port = Integer.parseInt(args.getString("port", ""));
            String marker = args.getString("marker", "");
            boolean expectRoute = "true".equals(args.getString("expect_route"));
            if (port < 1 || port > 65535 || !marker.matches("emberqa-[a-f0-9]{32}"))
                throw new IllegalArgumentException("Invalid fixture parameters");
            boolean preflight = "true".equals(args.getString("reach_fixture"));
            String phase = "connect";
            String actual;
            if (preflight) {
                try (Socket fixture = new Socket()) {
                    fixture.connect(new InetSocketAddress("10.0.2.2", port), 2_500);
                    result.putString("route_probe", "fixture-reachable");
                    finish(Activity.RESULT_OK, result);
                } catch (IOException failure) {
                    result.putString("route_probe", "fixture-unreachable");
                    result.putString("route_diagnostic", "host-preflight: " + failure);
                    finish(Activity.RESULT_CANCELED, result);
                }
                return;
            }
            try (Socket socket = new Socket()) {
                // TEST-NET-1; the runner blocks this destination outside the fixture tunnel.
                socket.connect(new InetSocketAddress("192.0.2.55", port), 2_500);
                phase = "request";
                socket.setSoTimeout(2_500);
                socket.getOutputStream().write(
                    "GET /marker HTTP/1.0\r\nHost: fixture.invalid\r\nConnection: close\r\n\r\n"
                        .getBytes(StandardCharsets.US_ASCII));
                phase = "response";
                ByteArrayOutputStream response = new ByteArrayOutputStream();
                byte[] chunk = new byte[512];
                while (response.size() < 2048) {
                    int count = socket.getInputStream().read(chunk);
                    if (count < 0) break;
                    response.write(chunk, 0, count);
                }
                actual = response.toString("US-ASCII");
            } catch (IOException notReachable) {
                actual = null;
                result.putString("route_diagnostic", phase + ": " + notReachable);
            }
            boolean routed = actual != null && actual.startsWith("HTTP/1.0 200 ")
                && actual.endsWith("\r\n\r\n" + marker + "\n");
            if (expectRoute && routed || !expectRoute && actual == null) {
                result.putString("route_probe", routed ? "exact-marker" : "unreachable");
                outcome = Activity.RESULT_OK;
            } else {
                result.putString("route_probe", actual == null ? "unexpected-unreachable" : "unexpected-response");
            }
        } catch (RuntimeException invalid) {
            result.putString("route_probe", "invalid-probe");
        }
        finish(outcome, result);
    }
}
