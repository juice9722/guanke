package edu.ustc.classroom.service;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Single-instance request barrier: a closure cannot overtake an already authorized write or upload. */
@Component
public class AccountActions {
    private static final class Entry {
        final ReentrantReadWriteLock lock = new ReentrantReadWriteLock(true);
        int references;
    }
    private final Map<String, Entry> active = new HashMap<>();
    public final class Permit implements AutoCloseable {
        private final String name;
        private final Entry entry;
        private final Lock lock;
        private Permit(String name, Entry entry, Lock lock) {
            this.name = name;
            this.entry = entry;
            this.lock = lock;
        }
        @Override public void close() {
            lock.unlock();
            release(name, entry);
        }
    }
    public Permit enter(String name, boolean closing) {
        Entry entry;
        synchronized (active) {
            if (!active.containsKey(name) && active.size() >= 4096) { throw busy(); }
            entry = active.computeIfAbsent(name, ignored -> new Entry());
            entry.references++;
        }
        Lock lock = closing ? entry.lock.writeLock() : entry.lock.readLock();
        try {
            if (!lock.tryLock(5, TimeUnit.SECONDS)) {
                release(name, entry);
                throw busy();
            }
            return new Permit(name, entry, lock);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            release(name, entry);
            throw busy();
        }
    }
    private void release(String name, Entry entry) {
        synchronized (active) { if (--entry.references == 0) { active.remove(name, entry); } }
    }
    private BusinessException busy() { return new BusinessException(HttpStatus.CONFLICT, "账号仍有操作正在完成，请稍后重试"); }
}
