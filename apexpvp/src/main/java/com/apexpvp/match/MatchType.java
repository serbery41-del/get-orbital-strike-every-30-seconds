package com.apexpvp.match;

/** How a match was created. Only RANKED_QUEUE changes ratings. */
public enum MatchType {
    RANKED_QUEUE("Ranked"), CASUAL_QUEUE("Casual"), DUEL("Duel"), PARTY_SPLIT("Party split"), PARTY_FFA("Party FFA"), PARTY_VS_PARTY("Party duel");

    public final String pretty;

    MatchType(String pretty) { this.pretty = pretty; }

    public boolean ranked() { return this == RANKED_QUEUE; }
}
