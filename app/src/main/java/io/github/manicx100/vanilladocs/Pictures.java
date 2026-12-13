package io.github.manicx100.vanilladocs;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;

/** One active section, independent of the document and save queues. */
final class Pictures {
    private final ExecutorService worker = new ThreadPoolExecutor(0,1,10,TimeUnit.SECONDS,
        new LinkedBlockingQueue<>());
    private Future<?> pending;

    void cancel() {
        if (pending != null) pending.cancel(true);
        pending = null;
    }

    void close() {
        cancel();
        worker.shutdownNow();
    }

    void load(Runnable task) {
        pending = worker.submit(task);
    }

    static Bitmap read(File cache, String uri) throws IOException {
        // Docs supplies a temporary content URI. Never forward the account token.
        URL url = new URL(uri);
        if (!url.getProtocol().equals("https")) throw new IOException();
        HttpURLConnection connection = (HttpURLConnection)url.openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(6000);
        connection.setReadTimeout(8000);
        try {
            if (connection.getResponseCode() != 200) throw new IOException();
            try (InputStream stream = connection.getInputStream()) {
                return decode(cache,stream);
            }
        } finally {
            connection.disconnect();
        }
    }

    static Bitmap decode(File cache, InputStream stream) throws IOException {
        File temp = File.createTempFile("image-",null,cache);
        try (RandomAccessFile file = new RandomAccessFile(temp,"rw")) {
            // Keep only the descriptor while reading, even if the process exits.
            if (!temp.delete()) throw new IOException();
            byte[] buffer = new byte[16384];
            int remaining = 16*1024*1024;
            while (!Thread.currentThread().isInterrupted()) {
                int n = stream.read(buffer);
                if (n == -1) break;
                remaining -= n;
                if (remaining < 0) throw new IOException();
                file.write(buffer,0,n);
            }
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            file.seek(0);
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFileDescriptor(file.getFD(),null,opts);
            if (opts.outWidth <= 0 || opts.outHeight <= 0) throw new IOException();
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = 1;
            while (Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize > 2048) opts.inSampleSize *= 2;
            file.seek(0);
            Bitmap bitmap = BitmapFactory.decodeFileDescriptor(file.getFD(),null,opts);
            if (bitmap == null) throw new IOException();
            return bitmap;
        } finally {
            if (temp.exists()) temp.delete();
        }
    }
}
