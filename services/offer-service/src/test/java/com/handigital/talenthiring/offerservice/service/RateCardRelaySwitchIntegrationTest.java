package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.client.ApplicationOutcomeClient;
import com.handigital.talenthiring.offerservice.client.ClaimedOutboxEvent;
import com.handigital.talenthiring.offerservice.client.OutcomeDeliveryResult;
import com.handigital.talenthiring.offerservice.config.OutboxRelayProperties;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.repository.OfferRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * The Batch 3 rollback switch, set the way an operator would: the
 * OFFER_OUTBOX_RELAY_RATE_CARD_EVENTS_ENABLED environment variable, through
 * application.yaml. Against real Testcontainers PostgreSQL, with the HTTP
 * client mocked (its classification is ApplicationOutcomeClientTest).
 */
@SpringBootTest
@TestPropertySource(properties = "OFFER_OUTBOX_RELAY_RATE_CARD_EVENTS_ENABLED=false")
class RateCardRelaySwitchIntegrationTest {

    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final String TENANT = "tenant-a";

    @Autowired
    private OfferOutcomeRelay relay;

    @Autowired
    private OutboxRelayProperties properties;

    @Autowired
    private OfferRepository offerRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private ApplicationOutcomeClient client;

    private OffsetDateTime now;

    @BeforeEach
    @org.junit.jupiter.api.AfterEach
    void clean() {
        com.handigital.talenthiring.offerservice.testsupport.RateCardTestData.deleteAllRateCards(jdbcTemplate);
        jdbcTemplate.update("delete from offer_outbox");
        jdbcTemplate.update("delete from offers");
        now = OffsetDateTime.now(IST).truncatedTo(ChronoUnit.MICROS);
    }

    @Test
    void theEnvironmentVariableTurnsTheSwitchOff() {
        assertFalse(properties.rateCardEventsEnabled());
    }

    @Test
    void switchedOff_rateCardEventsStayPendingAndUntouched_whileOfferOutcomesFlow() {
        UUID sent = event(offer(), "RateCardSent", now.minusMinutes(5));
        UUID accepted = event(offer(), "RateCardAccepted", now.minusMinutes(4));
        UUID offerOutcome = event(offer(), "OfferAccepted", now.minusMinutes(3));
        List<String> delivered = Collections.synchronizedList(new ArrayList<>());
        when(client.deliver(any())).thenAnswer(invocation -> {
            delivered.add(((ClaimedOutboxEvent) invocation.getArgument(0)).eventType());
            return OutcomeDeliveryResult.delivered();
        });

        assertEquals(new OfferOutcomeRelay.RunSummary(1, 1, 0, 0), relay.runOnce(now));
        assertEquals(new OfferOutcomeRelay.RunSummary(0, 0, 0, 0), relay.runOnce(now.plusDays(1)));

        assertEquals(List.of("OfferAccepted"), delivered);
        assertEquals("DELIVERED", row(offerOutcome).get("status"));
        for (UUID held : List.of(sent, accepted)) {
            Map<String, Object> row = row(held);
            assertEquals("PENDING", row.get("status"));
            assertEquals(0, row.get("attempts"));
            assertEquals(null, row.get("last_error"));
        }
    }

    private Offer offer() {
        Offer offer = new Offer(TENANT, UUID.randomUUID(), 501, UUID.randomUUID(), 20, "hr.user",
                "Asha Candidate", "Backend Engineer", EmploymentType.FREELANCER, new BigDecimal("2400000.00"), "INR");
        offer.setExpiresAt(now.plusDays(7));
        return offerRepository.save(offer);
    }

    private UUID event(Offer offer, String eventType, OffsetDateTime at) {
        UUID id = UUID.randomUUID();
        UUID rateCardId = eventType.startsWith("RateCard")
                ? com.handigital.talenthiring.offerservice.testsupport.RateCardTestData
                        .cardForOffer(jdbcTemplate, offer.getId())
                : null;
        jdbcTemplate.update("""
                insert into offer_outbox (id, tenant_id, offer_id, application_id, event_type, event_version,
                                          payload, status, attempts, next_attempt_at, created_at,
                                          rate_card_id, card_version)
                values (?, ?, ?, ?, ?, 1, '{}'::jsonb, 'PENDING', 0, ?, ?, ?, ?)""",
                id, TENANT, offer.getId(), offer.getApplicationId(), eventType, at, at,
                rateCardId, rateCardId == null ? null : 1);
        return id;
    }

    private Map<String, Object> row(UUID id) {
        return jdbcTemplate.queryForMap("select * from offer_outbox where id = ?", id);
    }
}
