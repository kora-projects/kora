package io.koraframework.s3.client.kora.impl;

import io.koraframework.s3.client.kora.impl.xml.CompleteMultipartUploadRequest;
import io.koraframework.s3.client.kora.model.response.ListBucketResult;
import io.koraframework.s3.client.kora.model.response.ListMultipartUploadsResult;
import io.koraframework.s3.client.kora.model.response.ListPartsResult;
import io.koraframework.s3.client.kora.model.response.UploadedPart;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

final class S3XmlMapper {

    private S3XmlMapper() {}

    static ListBucketResult toListBucketResult(String bucket, io.koraframework.s3.client.kora.impl.xml.ListBucketResult xml) {
        var items = new ArrayList<ListBucketResult.ListBucketItem>(xml.contents() == null ? 0 : xml.contents().size());
        if (xml.contents() != null) {
            for (var content : xml.contents()) {
                items.add(new ListBucketResult.ListBucketItem(
                    bucket,
                    content.key(),
                    content.eTag(),
                    content.checksumType(),
                    content.checksumAlgorithm(),
                    Instant.from(DateTimeFormatter.ISO_OFFSET_DATE_TIME.parse(content.lastModified())),
                    content.size(),
                    content.storageClass(),
                    content.owner() == null ? null : new ListBucketResult.ListBucketItemOwner(content.owner().displayName(), content.owner().id())
                ));
            }
        }
        return new ListBucketResult(xml.commonPrefixes(), xml.keyCount(), xml.nextContinuationToken(), items);
    }

    static ListMultipartUploadsResult toListMultipartUploadsResult(io.koraframework.s3.client.kora.impl.xml.ListMultipartUploadsResult xml) {
        var uploads = new ArrayList<ListMultipartUploadsResult.Upload>();
        for (var upload : xml.uploads()) {
            uploads.add(new ListMultipartUploadsResult.Upload(upload.key(), upload.uploadId(), upload.initiated()));
        }
        return new ListMultipartUploadsResult(xml.nextKeyMarker(), xml.nextUploadIdMarker(), uploads);
    }

    static ListPartsResult toListPartsResult(io.koraframework.s3.client.kora.impl.xml.ListPartsResult xml) {
        var parts = new ArrayList<UploadedPart>(xml.parts().size());
        for (var part : xml.parts()) {
            parts.add(new UploadedPart(
                part.checksumCRC32(),
                part.checksumCRC32C(),
                part.checksumCRC64NVME(),
                part.checksumSHA1(),
                part.checksumSHA256(),
                part.eTag(),
                part.partNumber(),
                part.size()
            ));
        }
        return new ListPartsResult(xml.partNumberMarker(), xml.nextPartNumberMarker(), xml.isTruncated(), parts);
    }

    static CompleteMultipartUploadRequest toCompleteMultipartUploadRequest(List<UploadedPart> uploadedParts) {
        var parts = new ArrayList<CompleteMultipartUploadRequest.Part>();
        for (var part : uploadedParts) {
            parts.add(new CompleteMultipartUploadRequest.Part(
                part.checksumCRC32(),
                part.checksumCRC32C(),
                part.checksumCRC64NVME(),
                part.checksumSHA1(),
                part.checksumSHA256(),
                part.eTag(),
                part.partNumber()
            ));
        }
        return new CompleteMultipartUploadRequest(parts);
    }
}
