package com.sizylift.backend.funnel.service;

import com.sizylift.backend.funnel.dto.FunnelEvent;
import com.sizylift.backend.funnel.repository.FunnelRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class FunnelService {
    private static final ZoneId MOSCOW = ZoneId.of("Europe/Moscow");
    private static final int MAX_DAYS = 366;
    private static final int PER_MINUTE = 1200;
    private static final int TOTAL_PER_MINUTE = 30000;
    private final Map<String, Integer> requests = new HashMap<>();
    private final FunnelRepository repository;
    private final Clock clock;
    private long minute;
    private int total;

    public FunnelService(FunnelRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    private synchronized boolean allowed(String address) {
        long current = clock.instant().getEpochSecond() / 60;
        if (minute != current) {
            requests.clear();
            total = 0;
            minute = current;
        }
        if (total >= TOTAL_PER_MINUTE || requests.merge(address, 1, Integer::sum) > PER_MINUTE) return false;
        total++;
        return true;
    }

    public boolean accept(FunnelEvent event, String address) {
        if (!allowed(address)) return false;
        repository.insert(event);
        return true;
    }

    @Transactional(readOnly = true, timeout = 20)
    public List<Map<String, Object>> report(LocalDate from, LocalDate to, FunnelEvent.Device device,
                                             String source, String campaign) {
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        if (days < 1 || days > MAX_DAYS || from.getYear() < 2000 || to.getYear() > 9998) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return repository.report(from.minusDays(days), from, to.plusDays(1), MOSCOW,
                device == null ? "" : device.name(), source, campaign);
    }

    @Scheduled(cron = "0 30 3 * * *")
    public void cleanup() {
        repository.cleanup();
    }
}
