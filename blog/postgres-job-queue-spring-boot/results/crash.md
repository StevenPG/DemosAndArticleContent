| Queue | Setting | From pickup to rescue, s | From kill -9 to rescue, s | Every run, from kill -9 |
| --- | --- | --- | --- | --- |
| handwritten | 10 s lease | 10.1 (10.0-10.1) | 6.9 (6.3-7.1) | 6.9, 7.0, 6.8, 6.3, 7.1 |
| pgmq | 10 s lease | 10.0 (10.0-10.1) | 7.0 (6.9-7.1) | 7.1, 7.0, 7.0, 6.9, 7.0 |
| kafka-share-group | defaults, 16 partitions | 47.7 (3.8-48.0) | 44.3 (0.1-44.3) | 0.1, 44.3, 44.3, 0.1, 44.3 |
| kafka-share-group | defaults, 1 partition | 3.7 (3.5-3.7) | 0.1 (0.1-0.1) | 0.1, 0.1, 0.1, 0.1, 0.1 |
| kafka | defaults, 16 partitions | 48.1 (48.1-48.2) | 44.7 (44.6-44.9) | 44.6, 44.8, 44.7, 44.9, 44.7 |
