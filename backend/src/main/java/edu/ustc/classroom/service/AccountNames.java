package edu.ustc.classroom.service;

import edu.ustc.classroom.repository.AccountRepository;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class AccountNames {
    private final AccountRepository accounts;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Window> sources = new HashMap<>();
    private Window global;
    private record Window(Instant started, int count) { }
    public record Availability(String username, boolean available, List<String> suggestions) { }

    @Autowired
    public AccountNames(AccountRepository accounts) { this(accounts, Clock.systemUTC()); }
    AccountNames(AccountRepository accounts, Clock clock) {
        this.accounts = accounts;
        this.clock = clock;
    }
    public Availability check(String username, String source) {
        reserve(source);
        String name = username == null ? "" : username.strip();
        if (!name.matches("[a-z0-9][a-z0-9_.-]{2,39}")) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "账号为3–40位小写字母、数字或 ._-，以字母或数字开头");
        }
        if (available(name)) { return new Availability(name, true, List.of()); }
        String stem = name.substring(0, Math.min(35, name.length()));
        var suggestions = new ArrayList<String>();
        for (int attempt = 0; attempt < 12 && suggestions.size() < 3; attempt++) {
            String candidate = stem + (1000 + random.nextInt(9000));
            if (!suggestions.contains(candidate) && available(candidate)) { suggestions.add(candidate); }
        }
        return new Availability(name, false, List.copyOf(suggestions));
    }
    private boolean available(String name) {
        return !accounts.existsById(name) && !accounts.isRetired(AccountService.retiredLoginDigest(name));
    }
    private synchronized void reserve(String source) {
        Instant now = clock.instant();
        if (global == null || expired(global, now)) { global = new Window(now, 0); }
        Window current = sources.get(source);
        if (current == null || expired(current, now)) { current = new Window(now, 0); }
        if (global.count() >= 1200 || current.count() >= 120) { reject(); }
        if (!sources.containsKey(source) && sources.size() >= 4096) {
            sources.entrySet().removeIf(entry -> expired(entry.getValue(), now));
            if (sources.size() >= 4096) { reject(); }
        }
        sources.put(source, new Window(current.started(), current.count() + 1));
        global = new Window(global.started(), global.count() + 1);
    }
    private boolean expired(Window window, Instant now) { return !now.isBefore(window.started().plusSeconds(60)); }
    private void reject() { throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "查询过于频繁，请稍后再试"); }
}
