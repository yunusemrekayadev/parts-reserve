package dev.partsreserve.domain;

import static org.assertj.core.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class InventoryRequestTest {
    @Test
    void parsesAndNormalizesAWorkOrder() {
        var id = UUID.randomUUID();
        var request = Inventory.Request.parse(id.toString(), " wo-123 ", "2", "120");
        assertThat(request).isEqualTo(new Inventory.Request(id, "WO-123", 2, 120));
        assertThat(request.valid()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"WO-12,0,30", "WO-12,1001,120", "WO-12,2,45", "Bad value,2,120", "X,2,120"})
    void invalidQuantityDurationOrWorkOrderIsRejected(String job, String quantity, String duration) {
        assertThatIllegalArgumentException().isThrownBy(() ->
                Inventory.Request.parse(UUID.randomUUID().toString(), job, quantity, duration));
    }

    @Test
    void stockAvailabilityAndLocalizedNamesAreDerived() {
        var part = new Inventory.Part(1, "SKU-101", "Sealed bearing", "Sızdırmaz rulman", "mechanical", "A1", 5, 3, 2);
        assertThat(part.available()).isEqualTo(2);
        assertThat(part.low()).isTrue();
        assertThat(part.name("tr")).isEqualTo("Sızdırmaz rulman");
        assertThat(part.name("en")).isEqualTo("Sealed bearing");
    }
}
