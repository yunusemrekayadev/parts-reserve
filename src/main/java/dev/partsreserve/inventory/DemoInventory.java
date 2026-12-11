package dev.partsreserve.inventory;

import static dev.partsreserve.domain.Inventory.*;

import java.util.UUID;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "parts.demo", havingValue = "true")
public class DemoInventory implements ApplicationRunner {
    private final InventoryStore store;
    private final InventoryService inventory;

    public DemoInventory(InventoryStore store, InventoryService inventory) {
        this.store = store;
        this.inventory = inventory;
    }

    @Override
    public void run(ApplicationArguments args) {
        var owner = new Actor("stockroom", true);
        inventory.addPart("BRG-6204", "Sealed ball bearing", "Sızdırmaz rulman", "mechanical", "A-04", 5, 28, owner);
        inventory.addPart("BLT-A42", "A42 drive belt", "A42 tahrik kayışı", "mechanical", "B-12", 4, 8, owner);
        inventory.addPart("SNS-M12", "M12 proximity sensor", "M12 yaklaşım sensörü", "electrical", "C-06", 3, 5, owner);
        inventory.addPart("GLV-N100", "Nitrile gloves, box", "Nitril eldiven, kutu", "consumables", "D-02", 8, 36, owner);
        inventory.addPart("FUS-10A", "10 A ceramic fuse", "10 A seramik sigorta", "electrical", "C-11", 5, 18, owner);
        inventory.addPart("SLT-577", "Thread sealant", "Diş sızdırmazlık malzemesi", "consumables", "D-07", 5, 4, owner);
        var planner = new Actor("planner", false);
        inventory.reserve(store.partBySku("BRG-6204").orElseThrow(),
                new Request(new UUID(0, 1), "WO-1042", 6, 1440), planner);
        inventory.reserve(store.partBySku("SNS-M12").orElseThrow(),
                new Request(new UUID(0, 2), "WO-1049", 3, 1440), planner);
        inventory.reserve(store.partBySku("BLT-A42").orElseThrow(),
                new Request(new UUID(0, 3), "WO-1053", 2, 1440), planner);
    }
}
