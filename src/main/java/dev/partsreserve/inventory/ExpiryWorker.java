package dev.partsreserve.inventory;

import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "parts.expiry.enabled", havingValue = "true", matchIfMissing = true)
public class ExpiryWorker {
    private final InventoryStore store;
    private final InventoryService inventory;
    private final Clock clock;

    public ExpiryWorker(InventoryStore store, InventoryService inventory, Clock clock) {
        this.store = store;
        this.inventory = inventory;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${parts.expiry.delay}")
    public void releaseExpiredReservations() {
        for (var id : store.due(clock.instant())) {
            inventory.expire(id);
        }
    }
}
