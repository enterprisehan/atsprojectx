package com.handigital.talenthiring.offerservice.entity;

/**
 * The billing bases a rate card can use. The same vocabulary as legacy
 * {@code rate_cards.BILLING_TYPES}: the Freelancer Portal validates the value
 * against its own copy and rejects anything else, so a new basis here would be a
 * rejected hand-off, not a new feature.
 */
public enum BillingType {
    HOURLY,
    DAILY,
    WEEKLY,
    MONTHLY,
    /** Fixed price for the whole engagement. */
    FIXED
}
