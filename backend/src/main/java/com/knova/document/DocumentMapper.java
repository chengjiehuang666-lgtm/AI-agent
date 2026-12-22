package com.knova.document;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface DocumentMapper extends BaseMapper<Document> {

    @Delete("DELETE FROM documents WHERE knowledge_base_id = #{kbId}")
    int deleteByKnowledgeBaseId(@Param("kbId") Long kbId);

    /**
     * 文档列表（含字符数）：左连分片表把每份文档的分片字数求和，
     * 知识库页表格「字符数」列直接用，不用前端逐份拉分片。
     * knowledgeBaseId 为空查全部。
     */
    @Select("SELECT d.id, d.knowledge_base_id AS knowledgeBaseId, d.file_name AS fileName, "
            + "d.file_path AS filePath, d.file_size AS fileSize, d.content_type AS contentType, "
            + "d.status, d.error_message AS errorMessage, d.chunk_count AS chunkCount, "
            + "COALESCE(SUM(char_length(c.content)), 0) AS charCount, "
            + "d.version, d.created_by AS createdBy, d.created_at AS createdAt, d.updated_at AS updatedAt "
            + "FROM documents d JOIN knowledge_bases kb ON kb.id = d.knowledge_base_id "
            + "LEFT JOIN document_chunks c ON c.document_id = d.id "
            + "WHERE kb.created_by = #{ownerId} "
            + "AND (CAST(#{kbId} AS BIGINT) IS NULL OR d.knowledge_base_id = #{kbId}) "
            + "GROUP BY d.id, kb.created_by ORDER BY d.created_at DESC")
    List<Document> listWithCharCount(@Param("kbId") Long kbId, @Param("ownerId") Long ownerId);
}
