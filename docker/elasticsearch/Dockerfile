# Elasticsearch 9.5.7 멀티 플랫폼 인덱스(amd64, arm64)
# 다이제스트를 바꾸면 docker-compose.yml의 로컬 이미지 태그도 같은 버전으로 변경(이름이 같으면 compose가 다시 빌드하지 않음)
ARG ELASTICSEARCH_BASE_IMAGE=docker.io/library/elasticsearch@sha256:5de5288b464c7bc4445637979d505255fc673fa45ad938ba846badc866c4464d
FROM ${ELASTICSEARCH_BASE_IMAGE}

RUN test -f /usr/share/elasticsearch/modules/repository-s3/plugin-descriptor.properties \
    && /usr/share/elasticsearch/bin/elasticsearch-plugin install --batch analysis-nori \
    && /usr/share/elasticsearch/bin/elasticsearch-plugin list | grep -Fx analysis-nori
