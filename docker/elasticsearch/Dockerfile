# Elasticsearch 8.19.26 멀티 플랫폼 인덱스(amd64, arm64)
ARG ELASTICSEARCH_BASE_IMAGE=docker.io/library/elasticsearch@sha256:e17c4d0d7220e9097af41c881f49d9fc649af226d8495f0e1083b8dd1bbda2d3
FROM ${ELASTICSEARCH_BASE_IMAGE}

RUN test -f /usr/share/elasticsearch/modules/repository-s3/plugin-descriptor.properties \
    && /usr/share/elasticsearch/bin/elasticsearch-plugin install --batch analysis-nori \
    && /usr/share/elasticsearch/bin/elasticsearch-plugin list | grep -Fx analysis-nori
