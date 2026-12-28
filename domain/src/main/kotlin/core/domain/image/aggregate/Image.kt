package core.domain.image.aggregate

import core.domain.image.enums.ImageContentType
import core.domain.image.vo.ImageId
import core.domain.member.vo.MemberId
import java.time.Instant

/**
 * 업로드된 이미지의 메타데이터. 원본 바이트는 비공개 오브젝트 스토리지의 [objectKey] 에 있다.
 * objectKey 는 서버가 만든 UUID 로만 정하며(images/{UUID}) 외부로 노출하지 않는다.
 */
class Image(
    val id: ImageId? = null,
    val ownerMemberId: MemberId,
    val objectKey: String,
    val contentType: ImageContentType,
    val size: Long,
    val createdAt: Instant,
    /** 업로드할 때 받은 원본 파일명. 표시용이며, 파일명 없이 올렸거나 기능 도입 전 이미지는 null */
    val originalFileName: String? = null,
    /** 검증한 원본 바이트의 SHA-256(소문자 hex). 기능 도입 전 이미지는 null 이며 내용 중복 판정에서 제외한다 */
    val contentSha256: String? = null,
) {
    fun isOwnedBy(memberId: MemberId): Boolean = ownerMemberId == memberId

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Image) return false
        return id == other.id && objectKey == other.objectKey
    }

    override fun hashCode(): Int = 31 * (id?.hashCode() ?: 0) + objectKey.hashCode()

    override fun toString(): String =
        "Image(id=$id, ownerMemberId=$ownerMemberId, contentType=$contentType, size=$size)"

    companion object {
        /** 확정 이미지 키의 접두사. 업로드 중인 객체(uploads/)와 섞이지 않는다. */
        const val OBJECT_KEY_PREFIX = "images/"

        fun create(
            ownerMemberId: MemberId,
            objectKey: String,
            contentType: ImageContentType,
            size: Long,
            createdAt: Instant,
            originalFileName: String? = null,
            contentSha256: String? = null,
        ): Image =
            Image(
                ownerMemberId = ownerMemberId,
                objectKey = objectKey,
                contentType = contentType,
                size = size,
                originalFileName = originalFileName,
                createdAt = createdAt,
                contentSha256 = contentSha256,
            )
    }
}
