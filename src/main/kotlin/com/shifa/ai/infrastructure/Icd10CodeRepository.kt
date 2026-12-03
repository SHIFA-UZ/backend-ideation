package com.shifa.ai.infrastructure

import com.shifa.ai.domain.Icd10Code
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface Icd10CodeRepository : JpaRepository<Icd10Code, String> {

    /**
     * Production-grade hybrid search using:
     * - exact code match / prefix match (highest priority)
     * - full-text ranking (tsvector)
     * - trigram similarity (pg_trgm) for typo tolerance (lower weight)
     *
     * Returns raw rows with a computed score to allow smarter ranking downstream.
     */
    @Query(
        value = """
        SELECT
          c.code as code,
          c.title as title,
          c.title_ru as titleRu,
          c.title_uz as titleUz,
          c.keywords as keywords,
          c.parent_code as parentCode,
          (
            -- Hard priority for code matches (first typed token with its dots, e.g. k04.5)
            CASE
              WHEN length(trim(:qCode)) > 0 AND lower(c.code) = :qCode THEN 1000
              WHEN length(trim(:qCode)) > 0 AND lower(c.code) LIKE (:qCode || '%') THEN 700
              ELSE 0
            END
            +
            -- Incremental / prefix-friendly substring match on localized titles (not whole-token FTS)
            CASE
              WHEN length(trim(:qCore)) >= 2 AND lower(coalesce(c.title_uz, '')) LIKE '%' || lower(trim(:qCore)) || '%' THEN 220
              WHEN length(trim(:qCore)) >= 2 AND lower(coalesce(c.title_ru, '')) LIKE '%' || lower(trim(:qCore)) || '%' THEN 210
              WHEN length(trim(:qCore)) >= 2 AND lower(c.title) LIKE '%' || lower(trim(:qCore)) || '%' THEN 200
              WHEN length(trim(:qCore)) >= 2 AND lower(coalesce(c.keywords, '')) LIKE '%' || lower(trim(:qCore)) || '%' THEN 120
              ELSE 0
            END
            +
            -- Full-text rank (titles + keywords); works best for complete words / synonyms
            (ts_rank_cd(c.search_tsv, websearch_to_tsquery('simple', :qTs)) * 200)
            +
            -- Trigram similarity (typo tolerance)
            (GREATEST(
              similarity(c.title, :qRaw),
              similarity(COALESCE(c.title_ru, ''), :qRaw),
              similarity(COALESCE(c.title_uz, ''), :qRaw),
              similarity(COALESCE(c.keywords, ''), :qRaw)
            ) * 80)
          ) as score
        FROM icd10_codes c
        WHERE
          -- Partial typing: substring over what the user actually typed (:qCore), min 2 chars to avoid noise
          (length(trim(:qCore)) >= 2 AND (
            lower(c.title) LIKE '%' || lower(trim(:qCore)) || '%'
            OR lower(coalesce(c.title_ru, '')) LIKE '%' || lower(trim(:qCore)) || '%'
            OR lower(coalesce(c.title_uz, '')) LIKE '%' || lower(trim(:qCore)) || '%'
            OR lower(coalesce(c.keywords, '')) LIKE '%' || lower(trim(:qCore)) || '%'
          ))
          -- ICD code prefix from first typed token (also allows single-letter code exploration)
          OR (length(trim(:qCode)) > 0 AND lower(c.code) LIKE (:qCode || '%'))
          OR c.search_tsv @@ websearch_to_tsquery('simple', :qTs)
          OR similarity(c.title, :qRaw) > :simThreshold
          OR similarity(COALESCE(c.title_ru, ''), :qRaw) > :simThreshold
          OR similarity(COALESCE(c.title_uz, ''), :qRaw) > :simThreshold
          OR similarity(COALESCE(c.keywords, ''), :qRaw) > :simThreshold
        ORDER BY score DESC, c.code ASC
        LIMIT :limit
        """,
        nativeQuery = true
    )
    fun searchRankedNative(
        @Param("qRaw") qRaw: String,
        @Param("qCore") qCore: String,
        @Param("qCode") qCode: String,
        @Param("qTs") qTs: String,
        @Param("simThreshold") simThreshold: Double,
        @Param("limit") limit: Int
    ): List<Icd10SearchRow>
}

interface Icd10SearchRow {
    fun getCode(): String
    fun getTitle(): String
    fun getTitleru(): String? // native alias -> getter is lowercased
    fun getTitleuz(): String?
    fun getKeywords(): String?
    fun getParentcode(): String?
    fun getScore(): Double
}

