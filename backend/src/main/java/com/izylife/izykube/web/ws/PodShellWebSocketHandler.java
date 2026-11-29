/*
 * IzyKube
 * Copyright (c) 2026-present Izylife Solutions s.r.l.
 * Author: Giuseppe Cassata
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License,
 * or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

package com.izylife.izykube.web.ws;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.izylife.izykube.services.KubernetesExplorerService;
import com.izylife.izykube.services.PodShellGateway;
import io.fabric8.kubernetes.client.dsl.ExecListener;
import io.fabric8.kubernetes.client.dsl.ExecWatch;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Bridge between the browser terminal and a container shell.
 * <p>
 * Browser → server: text frames with JSON, {@code {"type":"input","data":"ls\r"}} or
 * {@code {"type":"resize","cols":120,"rows":40}}. Server → browser: binary frames with the raw
 * terminal output (bytes, so multi-byte characters split across frames are rebuilt by the terminal).
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class PodShellWebSocketHandler extends TextWebSocketHandler {

    private static final String WATCH = "execWatch";
    private static final int SEND_TIME_LIMIT_MS = 10_000;
    private static final int BUFFER_LIMIT = 1024 * 1024;

    private final PodShellGateway gateway;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public void afterConnectionEstablished(WebSocketSession rawSession) {
        WebSocketSession session = new ConcurrentWebSocketSessionDecorator(rawSession, SEND_TIME_LIMIT_MS, BUFFER_LIMIT);
        Map<String, String> params = rawSession.getUri() == null ? Map.of()
                : UriComponentsBuilder.fromUri(rawSession.getUri()).build().getQueryParams().toSingleValueMap();
        try {
            ExecWatch watch = gateway.openShell(params.get("namespace"), params.get("pod"), params.get("container"),
                    new SocketOutput(session), new Listener(session));
            rawSession.getAttributes().put(WATCH, watch);
            log.info("Shell opened in {}/{} ({})", params.get("namespace"), params.get("pod"), params.get("container"));
        } catch (IllegalArgumentException | KubernetesExplorerService.ResourceNotFoundException ex) {
            close(session, CloseStatus.POLICY_VIOLATION, ex.getMessage());
        } catch (RuntimeException ex) {
            log.warn("Unable to open shell: {}", ex.getMessage());
            close(session, CloseStatus.SERVER_ERROR, "Unable to open the shell: " + ex.getMessage());
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        ExecWatch watch = (ExecWatch) session.getAttributes().get(WATCH);
        if (watch == null) {
            return;
        }
        JsonNode json = objectMapper.readTree(message.getPayload());
        switch (json.path("type").asText()) {
            case "input" -> {
                OutputStream input = watch.getInput();
                input.write(json.path("data").asText("").getBytes(StandardCharsets.UTF_8));
                input.flush();
            }
            case "resize" -> {
                int cols = json.path("cols").asInt(0);
                int rows = json.path("rows").asInt(0);
                if (cols > 0 && rows > 0 && cols < 1000 && rows < 1000) {
                    watch.resize(cols, rows);
                }
            }
            default -> { }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        ExecWatch watch = (ExecWatch) session.getAttributes().remove(WATCH);
        if (watch != null) {
            watch.close();
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("Shell transport error: {}", exception.getMessage());
        afterConnectionClosed(session, CloseStatus.SERVER_ERROR);
    }

    /** Close reasons are limited to 123 bytes by the WebSocket protocol. */
    static void close(WebSocketSession session, CloseStatus status, String reason) {
        try {
            if (session.isOpen()) {
                String text = reason == null ? "" : reason;
                while (text.getBytes(StandardCharsets.UTF_8).length > 120) {
                    text = text.substring(0, text.length() - 1);
                }
                session.close(status.withReason(text));
            }
        } catch (IOException ignored) {
            // already closed
        }
    }

    private static final class SocketOutput extends OutputStream {
        private final WebSocketSession session;

        SocketOutput(WebSocketSession session) {
            this.session = session;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            if (len > 0 && session.isOpen()) {
                byte[] data = new byte[len];
                System.arraycopy(b, off, data, 0, len);
                session.sendMessage(new BinaryMessage(data));
            }
        }
    }

    private record Listener(WebSocketSession session) implements ExecListener {
        @Override
        public void onFailure(Throwable t, Response failureResponse) {
            close(session, CloseStatus.SERVER_ERROR, "Shell failed: " + (t == null ? "unknown error" : t.getMessage()));
        }

        @Override
        public void onClose(int code, String reason) {
            close(session, CloseStatus.NORMAL, "Shell exited");
        }
    }
}
