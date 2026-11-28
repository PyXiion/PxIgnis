package ru.pyxiion.pxdev.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Owner-only Unix socket at {@code $PXDEV_SOCKET_DIR/<instance>.client.sock}, one request per connection: one
 * UTF-8 JSON line in, one UTF-8 JSON line out, followed by raw PNG bytes only when the reply carries them. Closing
 * the request stream cancels that request's queued and held work. The listener exists only while the client runs.
 */
final class SocketServer implements AutoCloseable {
    interface Handler {
        Reply handle(JsonObject request, RequestControl control);

        /** Called when the peer closes the request stream before the reply; scoped to that one request. */
        default void cancel(RequestControl control) {}
    }

    private static final int MAX_REQUEST = 64 * 1024;
    private static final Gson GSON = new GsonBuilder().serializeNulls().disableHtmlEscaping().create();

    private final ServerSocketChannel channel;
    private final Path path;
    private final Handler handler;
    private final ExecutorService workers;
    private final AtomicBoolean closed = new AtomicBoolean();

    static SocketServer start(String instance, Path directory, Handler handler) throws IOException {
        if (!directory.isAbsolute()) {
            throw new IOException("PXDEV_SOCKET_DIR is not absolute");
        }
        if (Files.isSymbolicLink(directory) || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("PXDEV_SOCKET_DIR is not a real directory");
        }
        if (hasGroupOrOther(directory)) {
            throw new IOException("PXDEV_SOCKET_DIR must be owner-only");
        }

        Path path = directory.resolve(instance + ".client.sock");
        if (path.toString().getBytes(StandardCharsets.UTF_8).length >= 108) {
            throw new IOException("socket path is too long");
        }
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("socket already exists: " + path);
        }

        ServerSocketChannel channel = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        boolean bound = false;
        try {
            channel.bind(UnixDomainSocketAddress.of(path));
            bound = true;
            setOwnerOnly(path, "rw-------");
        } finally {
            if (!bound) {
                channel.close();
            }
        }
        SocketServer server = new SocketServer(channel, path, handler);
        server.startAccepting();
        return server;
    }

    private SocketServer(ServerSocketChannel channel, Path path, Handler handler) {
        this.channel = channel;
        this.path = path;
        this.handler = handler;
        this.workers = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "pxdev-socket");
            thread.setDaemon(true);
            return thread;
        });
    }

    Path path() {
        return path;
    }

    private void startAccepting() {
        Thread thread = new Thread(this::acceptLoop, "pxdev-accept");
        thread.setDaemon(true);
        thread.start();
    }

    private void acceptLoop() {
        while (!closed.get()) {
            try {
                SocketChannel connection = channel.accept();
                workers.execute(() -> serve(connection));
            } catch (ClosedChannelException ex) {
                return;
            } catch (IOException ex) {
                if (closed.get() || !channel.isOpen()) {
                    return;
                }
                PxdevClient.LOGGER.warn("pxdev socket accept failed", ex);
            }
        }
    }

    private void serve(SocketChannel connection) {
        try (SocketChannel channel = connection) {
            InputStream in = new BufferedInputStream(Channels.newInputStream(channel), 8192);
            OutputStream out = Channels.newOutputStream(channel);
            byte[] line;
            try {
                line = readLine(in);
            } catch (IOException ex) {
                writeReply(out, Reply.error("rejected", ex.getMessage() == null ? "cannot read request" : ex.getMessage()));
                return;
            }
            if (line == null) {
                writeReply(out, Reply.error("rejected", "empty request"));
                return;
            }

            JsonObject request = parse(line);
            if (request == null) {
                writeReply(out, Reply.error("rejected", "invalid JSON request"));
                return;
            }

            RequestControl control = new RequestControl();
            AtomicBoolean finished = new AtomicBoolean();
            watchForClose(in, control, finished);
            Reply reply;
            try {
                reply = handler.handle(request, control);
            } catch (Throwable error) {
                PxdevClient.LOGGER.warn("pxdev socket request failed", error);
                reply = Reply.error("unknown", "internal bridge error");
            }
            finished.set(true);
            writeReply(out, reply);
        } catch (IOException ex) {
            if (!closed.get() && connection.isOpen()) {
                PxdevClient.LOGGER.debug("pxdev socket connection failed", ex);
            }
        }
    }

    private void watchForClose(InputStream in, RequestControl control, AtomicBoolean finished) {
        Thread thread = new Thread(() -> {
            try {
                while (in.read() != -1) {
                    // The protocol carries one request per connection; extra bytes do not start another request.
                }
            } catch (IOException ignored) {
            }
            if (!finished.get()) {
                control.cancel();
                try {
                    handler.cancel(control);
                } catch (Throwable error) {
                    PxdevClient.LOGGER.warn("pxdev request cancellation failed", error);
                }
            }
        }, "pxdev-request-close");
        thread.setDaemon(true);
        thread.start();
    }

    private static JsonObject parse(byte[] line) {
        String text = new String(line, StandardCharsets.UTF_8);
        if (text.endsWith("\r")) {
            text = text.substring(0, text.length() - 1);
        }
        try {
            JsonElement parsed = JsonParser.parseString(text);
            if (!parsed.isJsonObject()) {
                throw new IllegalArgumentException("not an object");
            }
            return parsed.getAsJsonObject();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private void writeReply(OutputStream out, Reply reply) throws IOException {
        byte[] header = (GSON.toJson(reply.json) + "\n").getBytes(StandardCharsets.UTF_8);
        out.write(header);
        if (reply.png != null) {
            out.write(reply.png);
        }
        out.flush();
    }

    private static byte[] readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(1024);
        int value;
        while ((value = in.read()) != -1) {
            if (value == '\n') {
                return buffer.toByteArray();
            }
            if (buffer.size() >= MAX_REQUEST) {
                throw new IOException("request exceeds 64 KiB");
            }
            buffer.write(value);
        }
        if (buffer.size() == 0) {
            return null;
        }
        throw new IOException("request is not LF-terminated");
    }

    private static boolean hasGroupOrOther(Path path) {
        try {
            Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS);
            for (PosixFilePermission permission : permissions) {
                if (permission.name().startsWith("GROUP_") || permission.name().startsWith("OTHERS_")) {
                    return true;
                }
            }
        } catch (IOException | UnsupportedOperationException ignored) {
            // Non-POSIX filesystems lack an owner model; the socket itself is still mode 0600 where supported.
        }
        return false;
    }

    private static void setOwnerOnly(Path path, String permissions) {
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(permissions));
        } catch (IOException | UnsupportedOperationException ignored) {
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        try {
            channel.close();
        } catch (IOException ignored) {
        }
        workers.shutdownNow();
        try {
            Files.deleteIfExists(path);
        } catch (IOException ex) {
            PxdevClient.LOGGER.warn("cannot remove pxdev socket {}", path, ex);
        }
    }
}
