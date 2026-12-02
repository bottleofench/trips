package com.tbank.trips.provider.kafka;

import com.tbank.trips.domain.StepType;
import com.tbank.trips.messaging.CommandAction;
import com.tbank.trips.messaging.StepCommand;
import com.tbank.trips.provider.FlightProvider;
import com.tbank.trips.provider.HotelProvider;
import com.tbank.trips.provider.InsuranceProvider;
import com.tbank.trips.provider.TransferProvider;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ProviderWorkerTest {
    private static final String QUEUED_FLIGHT_COMMAND = """
            {
              "orderId": "order",
              "step": "FLIGHT",
              "action": "BOOK",
              "bookingKey": "%s",
              "bookingId": null,
              "trip": {"origin": "OMS", "destination": "MOW"},
              "booking": {"offerId": "flight-offer", "direction": "OUTBOUND"}
            }
            """;

    @Test
    void acceptsQueuedV2CommandsWithAnOldTripFieldAndIgnoresLegacyBookingKeys() {
        var json = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        var flight = mock(FlightProvider.class);
        var hotel = mock(HotelProvider.class);
        var insurance = mock(InsuranceProvider.class);
        var transfer = mock(TransferProvider.class);
        KafkaTemplate<String, String> kafka = mock();
        var reservations = mock(ProviderReservations.class);
        var worker = new ProviderWorker(flight, hotel, insurance, transfer, kafka, json, reservations);

        worker.onCommand(QUEUED_FLIGHT_COMMAND.formatted("order:flight"));

        verifyNoInteractions(flight, hotel, insurance, transfer, kafka, reservations);

        String bookingKey = "v2:order:OUTBOUND:1";
        worker.onCommand(QUEUED_FLIGHT_COMMAND.formatted(bookingKey));

        var received = ArgumentCaptor.forClass(StepCommand.class);
        verify(reservations).handle(received.capture(), any(), any(), any());
        assertThat(received.getValue()).isEqualTo(new StepCommand("order", StepType.FLIGHT, CommandAction.BOOK,
                bookingKey, null, new StepCommand.BookingDetails("flight-offer", "OUTBOUND", null, null, null)));
        assertThat(json.valueToTree(received.getValue()).has("trip")).isFalse();
    }
}
