package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.NotificationEndpointEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.UUID;

@Mapper
public interface NotificationEndpointMapper extends BaseMapper<NotificationEndpointEntity> {

    @Select("SELECT * FROM notification_endpoints WHERE user_id = #{userId} ORDER BY created_at, id")
    List<NotificationEndpointEntity> findByUser(@Param("userId") UUID userId);

    @Select("SELECT * FROM notification_endpoints WHERE id = #{id} AND user_id = #{userId}")
    NotificationEndpointEntity findOwnedById(@Param("id") UUID id, @Param("userId") UUID userId);

    @Select("SELECT * FROM notification_endpoints WHERE id = #{id}")
    NotificationEndpointEntity findById(@Param("id") UUID id);

    @Select("SELECT count(*) FROM notification_endpoints WHERE user_id = #{userId}")
    int countByUser(@Param("userId") UUID userId);

    @Insert("""
            INSERT INTO notification_endpoints
                (id, user_id, kind, name, endpoint_ciphertext, enabled)
            VALUES
                (#{id}, #{userId}, #{kind}, #{name}, #{endpointCiphertext}, #{enabled})
            """)
    int insertEndpoint(@Param("id") UUID id,
                       @Param("userId") UUID userId,
                       @Param("kind") String kind,
                       @Param("name") String name,
                       @Param("endpointCiphertext") byte[] endpointCiphertext,
                       @Param("enabled") boolean enabled);

    @Update("""
            UPDATE notification_endpoints
            SET name = #{name}, enabled = #{enabled}, updated_at = now()
            WHERE id = #{id} AND user_id = #{userId}
            """)
    int updateMeta(@Param("id") UUID id, @Param("userId") UUID userId,
                   @Param("name") String name, @Param("enabled") boolean enabled);

    @Update("""
            UPDATE notification_endpoints
            SET name = #{name}, enabled = #{enabled}, endpoint_ciphertext = #{endpointCiphertext},
                updated_at = now()
            WHERE id = #{id} AND user_id = #{userId}
            """)
    int updateWithUrl(@Param("id") UUID id, @Param("userId") UUID userId,
                      @Param("name") String name, @Param("enabled") boolean enabled,
                      @Param("endpointCiphertext") byte[] endpointCiphertext);

    @Delete("DELETE FROM notification_endpoints WHERE id = #{id} AND user_id = #{userId}")
    int deleteOwned(@Param("id") UUID id, @Param("userId") UUID userId);
}
