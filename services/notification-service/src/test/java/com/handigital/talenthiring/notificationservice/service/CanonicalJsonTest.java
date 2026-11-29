package com.handigital.talenthiring.notificationservice.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CanonicalJsonTest {

    @Test
    void objectKeysAreSorted_atEveryLevel() {
        Map<String, Object> inner = new LinkedHashMap<>();
        inner.put("z", 1);
        inner.put("a", 2);
        Map<String, Object> outer = new LinkedHashMap<>();
        outer.put("b", inner);
        outer.put("a", List.of(true, "x"));

        assertEquals("{\"a\":[true,\"x\"],\"b\":{\"a\":2,\"z\":1}}", CanonicalJson.write(outer));
    }

    @Test
    void numbersUseTheirShortestPlainForm() {
        assertEquals("[2,2,1.5,0,100,-3]", CanonicalJson.write(List.of(
                2, 2.0, new BigDecimal("1.50"), 0.0, 1e2, -3L)));
    }

    @Test
    void stringsAreEscaped() {
        assertEquals("\"a\\\"b\\\\c\\nd\\u0001é\"", CanonicalJson.write("a\"b\\c\nd\u0001é"));
    }

    @Test
    void nullIsWritten() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("k", null);
        assertEquals("{\"k\":null}", CanonicalJson.write(map));
    }
}
