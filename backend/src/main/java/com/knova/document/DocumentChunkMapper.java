package com.knova.document;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 分片写入：向量列是 pgvector 的 vector(512)，MyBatis 没有现成类型，
 * 这里把 float 数组拼成 "[0.1,0.2,...]" 字符串，SQL 里用 ::vector 转型——简单、好讲。
 * （备选是自定义 TypeHandler，骨架阶段不引入。）
 */
@Mapper
public interface DocumentChunkMapper {

    @Insert("INSERT INTO document_chunks(document_id, knowledge_base_id, chunk_index, content, source, embedding) "
            + "VALUES (#{documentId}, #{knowledgeBaseId}, #{chunkIndex}, #{content}, #{source}, #{embedding}::vector)")
    int insertChunk(@Param("documentId") Long documentId,
                    @Param("knowledgeBaseId") Long knowledgeBaseId,
                    @Param("chunkIndex") int chunkIndex,
                    @Param("content") String content,
                    @Param("source") String source,
                    @Param("embedding") String embedding);

    @Delete("DELETE FROM document_chunks WHERE document_id = #{documentId}")
    int deleteByDocumentId(@Param("documentId") Long documentId);

    /** 分片预览：按序号返回某文档全部分片（不含向量，只读）。 */
    @Select("SELECT id, chunk_index AS chunkIndex, content, source, "
            + "char_length(content) AS charCount FROM document_chunks "
            + "WHERE document_id = #{documentId} ORDER BY chunk_index")
    List<ChunkView> listByDocumentId(@Param("documentId") Long documentId);

    /** 分片预览视图：序号、字数、正文、来源。 */
    record ChunkView(Long id, Integer chunkIndex, String content, String source, Integer charCount) {
    }

    @Delete("DELETE FROM document_chunks WHERE knowledge_base_id = #{kbId}")
    int deleteByKnowledgeBaseId(@Param("kbId") Long kbId);

    /** 把向量数组转成 pgvector 文本格式 "[v1,v2,...]"。 */
    static String toVectorLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(vector[i]);
        }
        return sb.append(']').toString();
    }
}
