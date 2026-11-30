#Requires -Version 5.1
#Requires -RunAsAdministrator
param()

$ErrorActionPreference = 'Stop'
$targetIp = '192.168.0.123'
$release = '20261120071622875'
$publicKey = '<RSAKeyValue><Modulus>ppZBDLXCT9yazcmdiFF82EKBBR1NemtOiMv4vP1vaqzYczzhs2DyWQ1jeMmGOFS6uaTb1kazjXIXD0CqFzxMHq17KG23BAcsAtBIH327GXv5TtJbWx660gsaUj5yF0gKjxQy1SW840R7U5URwk0rKR3pAd5xcPMIQRSkONqKLAQ3eYSk2asmMtU2zlyYIoy3XFH4DyOEYijJ2KNCv4xNOqRJHwoDu5SQ2sRmRK9XNoTnVyoqIqjI10dWhrb0qqL6Tfj0CaatEbv7jeS6lfQhV/f8QMsKDM0VtF/41Q96PeoGssuhOgwMT44lTzUBP3TartazBzzgWS2qKWw6DPF2LlzjG2V78nLL3g89ejvMqI/+XMc2BGVidGche2y2eXqv5N2By7CGxmS+6QDQRPx0qS19jJOgpMjLYawCG2w/T6lMb0rjImUgbDP4RO+ARAuamwHU6Vt1IqraVYOy//M3/ceZE/DWCsVh1TrFVb60EOlq+ECMYOia4lDEbDSEkzMV</Modulus><Exponent>AQAB</Exponent></RSAKeyValue>'
$worker = 'I1JlcXVpcmVzIC1WZXJzaW9uIDUuMQpwYXJhbShbc3dpdGNoXSRGdW5jdGlvbnNPbmx5KQoKJEVycm9yQWN0aW9uUHJlZmVyZW5jZSA9ICdTdG9wJwpBZGQtVHlwZSAtQXNzZW1ibHlOYW1lIFN5c3RlbS5JTy5Db21wcmVzc2lvbi5GaWxlU3lzdGVtCkFkZC1UeXBlIC1Bc3NlbWJseU5hbWUgU3lzdGVtLlNlY3VyaXR5CgpmdW5jdGlvbiBSZWFkLUdyZWV0aW5nUGFja2FnZSgkSW5ib3gsICRXb3JrLCAkSWQsICRQdWJsaWNLZXkpIHsKICAgIGlmICgkSWQgLW5vdG1hdGNoICdeXGR7MTd9JCcpIHsgdGhyb3cgJ0ludmFsaWQgcmVsZWFzZSBpZGVudGlmaWVyLicgfQogICAgJGFyY2hpdmUgPSBKb2luLVBhdGggJFdvcmsgIiRJZC56aXAiCiAgICAkcmVsZWFzZSA9IEpvaW4tUGF0aCAkV29yayAkSWQKICAgIGlmIChUZXN0LVBhdGggLUxpdGVyYWxQYXRoICRyZWxlYXNlKSB7IHRocm93ICdSZWxlYXNlIGFscmVhZHkgZXh0cmFjdGVkLicgfQogICAgdHJ5IHsKICAgICAgICBDb3B5LUl0ZW0gLUxpdGVyYWxQYXRoIChKb2luLVBhdGggJEluYm94ICIkSWQuemlwIikgLURlc3RpbmF0aW9uICRhcmNoaXZlIC1Gb3JjZQogICAgICAgICRzaWduYXR1cmUgPSBbQ29udmVydF06OkZyb21CYXNlNjRTdHJpbmcoKEdldC1Db250ZW50IC1MaXRlcmFsUGF0aCAoSm9pbi1QYXRoICRJbmJveCAiJElkLnNpZyIpIC1SYXcpLlRyaW0oKSkKICAgICAgICAkcnNhID0gTmV3LU9iamVjdCBTZWN1cml0eS5DcnlwdG9ncmFwaHkuUlNBQ3J5cHRvU2VydmljZVByb3ZpZGVyCiAgICAgICAgJHJzYS5QZXJzaXN0S2V5SW5Dc3AgPSAkZmFsc2UKICAgICAgICAkc2hhID0gW1NlY3VyaXR5LkNyeXB0b2dyYXBoeS5TSEEyNTZdOjpDcmVhdGUoKQogICAgICAgICRzdHJlYW0gPSBbSU8uRmlsZV06Ok9wZW5SZWFkKCRhcmNoaXZlKQogICAgICAgIHRyeSB7CiAgICAgICAgICAgICRyc2EuRnJvbVhtbFN0cmluZygkUHVibGljS2V5KQogICAgICAgICAgICBpZiAoISRyc2EuVmVyaWZ5SGFzaCgkc2hhLkNvbXB1dGVIYXNoKCRzdHJlYW0pLCBbU2VjdXJpdHkuQ3J5cHRvZ3JhcGh5LkNyeXB0b0NvbmZpZ106Ok1hcE5hbWVUb09JRCgnU0hBMjU2JyksCiAgICAgICAgICAgICAgICAgICAgJHNpZ25hdHVyZSkpIHsgdGhyb3cgJ0ludmFsaWQgcmVsZWFzZSBzaWduYXR1cmUuJyB9CiAgICAgICAgfSBmaW5hbGx5IHsgJHN0cmVhbS5EaXNwb3NlKCk7ICRzaGEuRGlzcG9zZSgpOyAkcnNhLkRpc3Bvc2UoKSB9CiAgICAgICAgW0lPLkNvbXByZXNzaW9uLlppcEZpbGVdOjpFeHRyYWN0VG9EaXJlY3RvcnkoJGFyY2hpdmUsICRyZWxlYXNlKQogICAgICAgIGlmICgoR2V0LUNvbnRlbnQgLUxpdGVyYWxQYXRoIChKb2luLVBhdGggJHJlbGVhc2UgJ3d3d3Jvb3RcZGVwbG95bWVudC1pZC50eHQnKSAtUmF3KS5UcmltKCkgLW5lICRJZCkgewogICAgICAgICAgICB0aHJvdyAnVGhlIHNpZ25lZCByZWxlYXNlIGlkZW50aWZpZXIgZG9lcyBub3QgbWF0Y2guJwogICAgICAgIH0KICAgICAgICBmb3JlYWNoICgkcmVxdWlyZWQgaW4gQCgnTGVIb2FuZ0Nsb3VkU2VydmVyLmRsbCcsJ0xlSG9hbmdDbG91ZFNlcnZlci5ydW50aW1lY29uZmlnLmpzb24nLCd3d3dyb290XGdyZWV0aW5nLXBsYXRmb3JtLmh0bWwnKSkgewogICAgICAgICAgICBpZiAoIShUZXN0LVBhdGggLUxpdGVyYWxQYXRoIChKb2luLVBhdGggJHJlbGVhc2UgJHJlcXVpcmVkKSAtUGF0aFR5cGUgTGVhZikpIHsgdGhyb3cgJ0luY29tcGxldGUgR3JlZXRpbmcgV2ViIHBhY2thZ2UuJyB9CiAgICAgICAgfQogICAgICAgICRyZWxlYXNlCiAgICB9IGZpbmFsbHkgewogICAgICAgIGlmIChUZXN0LVBhdGggLUxpdGVyYWxQYXRoICRhcmNoaXZlKSB7IFJlbW92ZS1JdGVtIC1MaXRlcmFsUGF0aCAkYXJjaGl2ZSAtRm9yY2UgfQogICAgfQp9CgpmdW5jdGlvbiBHZXQtR3JlZXRpbmdFbnZpcm9ubWVudCgkQ29uZmlnKSB7CiAgICAkYnl0ZXMgPSBbU2VjdXJpdHkuQ3J5cHRvZ3JhcGh5LlByb3RlY3RlZERhdGFdOjpVbnByb3RlY3QoW0NvbnZlcnRdOjpGcm9tQmFzZTY0U3RyaW5nKCRDb25maWcuU2VjcmV0cyksICRudWxsLCAnTG9jYWxNYWNoaW5lJykKICAgIFtUZXh0LkVuY29kaW5nXTo6VVRGOC5HZXRTdHJpbmcoJGJ5dGVzKSB8IENvbnZlcnRGcm9tLUpzb24KfQoKZnVuY3Rpb24gU3RhcnQtR3JlZXRpbmdQcm9jZXNzKCRDb25maWcsICREaXJlY3RvcnkpIHsKICAgIGlmICghKFRlc3QtUGF0aCAtTGl0ZXJhbFBhdGggJENvbmZpZy5EYXRhYmFzZSAtUGF0aFR5cGUgTGVhZikpIHsgdGhyb3cgJ0V4aXN0aW5nIFNRTGl0ZSBmaWxlIGlzIG1pc3NpbmcuJyB9CiAgICAkZGxsID0gSm9pbi1QYXRoICREaXJlY3RvcnkgJ0xlSG9hbmdDbG91ZFNlcnZlci5kbGwnCiAgICAkc3RhcnQgPSBbRGlhZ25vc3RpY3MuUHJvY2Vzc1N0YXJ0SW5mb106Om5ldygkQ29uZmlnLkRvdG5ldCwgKCciJyArICRkbGwgKyAnIicpKQogICAgJHN0YXJ0LldvcmtpbmdEaXJlY3RvcnkgPSAkRGlyZWN0b3J5CiAgICAkc3RhcnQuVXNlU2hlbGxFeGVjdXRlID0gJGZhbHNlCiAgICAkc3RhcnQuQ3JlYXRlTm9XaW5kb3cgPSAkdHJ1ZQogICAgJGVudmlyb25tZW50ID0gR2V0LUdyZWV0aW5nRW52aXJvbm1lbnQgJENvbmZpZwogICAgZm9yZWFjaCAoJGl0ZW0gaW4gJGVudmlyb25tZW50LlBTT2JqZWN0LlByb3BlcnRpZXMpIHsgJHN0YXJ0LkVudmlyb25tZW50VmFyaWFibGVzWyRpdGVtLk5hbWVdID0gW3N0cmluZ10kaXRlbS5WYWx1ZSB9CiAgICAkc3RhcnQuRW52aXJvbm1lbnRWYXJpYWJsZXNbJ0RBVEFCQVNFX1BBVEgnXSA9ICRDb25maWcuRGF0YWJhc2UKICAgICRzdGFydC5FbnZpcm9ubWVudFZhcmlhYmxlc1snQVNQTkVUQ09SRV9VUkxTJ10gPSAiaHR0cDovLzAuMC4wLjA6JCgkQ29uZmlnLlBvcnQpIgogICAgJHN0YXJ0LkVudmlyb25tZW50VmFyaWFibGVzWydBU1BORVRDT1JFX0VOVklST05NRU5UJ10gPSAnUHJvZHVjdGlvbicKICAgIFtEaWFnbm9zdGljcy5Qcm9jZXNzXTo6U3RhcnQoJHN0YXJ0KQp9CgpmdW5jdGlvbiBXYWl0LUdyZWV0aW5nSGVhbHRoeSgkQ29uZmlnLCAkUHJvY2VzcywgW2ludF0kU2Vjb25kcyA9IDI1KSB7CiAgICAkdW50aWwgPSBbRGF0ZVRpbWVdOjpVdGNOb3cuQWRkU2Vjb25kcygkU2Vjb25kcykKICAgICRiYXNlID0gImh0dHA6Ly8xMjcuMC4wLjE6JCgkQ29uZmlnLlBvcnQpIgogICAgd2hpbGUgKFtEYXRlVGltZV06OlV0Y05vdyAtbHQgJHVudGlsIC1hbmQgISRQcm9jZXNzLkhhc0V4aXRlZCkgewogICAgICAgIHRyeSB7CiAgICAgICAgICAgIGlmICgoUmVhZC1HcmVldGluZ0hlYWx0aCAiJGJhc2UvZ3JlZXRpbmctcGxhdGZvcm0uaHRtbCIpIC1ub3RtYXRjaCAnZ3JlZXRpbmctcGxhdGZvcm1cLmpzJykgeyB0aHJvdyAnR3JlZXRpbmcgUGxhdGZvcm0gcGFnZSBtaXNzaW5nLicgfQogICAgICAgICAgICBpZiAoKFJlYWQtR3JlZXRpbmdIZWFsdGggIiRiYXNlL2RlcGxveW1lbnQtaWQudHh0IikuVHJpbSgpIC1uZSBbSU8uUGF0aF06OkdldEZpbGVOYW1lKCRQcm9jZXNzLlN0YXJ0SW5mby5Xb3JraW5nRGlyZWN0b3J5KSkgewogICAgICAgICAgICAgICAgdGhyb3cgJ1dyb25nIHJ1bnRpbWUgaXMgc2VydmluZyB0aGUgcG9ydC4nCiAgICAgICAgICAgIH0KICAgICAgICAgICAgJG51bGwgPSBSZWFkLUdyZWV0aW5nSGVhbHRoICIkYmFzZS9hcGkvZmxlZXQvc3VtbWFyeSIKICAgICAgICAgICAgdHJ5IHsgJG51bGwgPSBSZWFkLUdyZWV0aW5nSGVhbHRoICIkYmFzZS9hcGkvZ3JlZXRpbmcvcGxhdGZvcm0vc3RvcmVzIiB9CiAgICAgICAgICAgIGNhdGNoIFtOZXQuV2ViRXhjZXB0aW9uXSB7CiAgICAgICAgICAgICAgICBpZiAoJF8uRXhjZXB0aW9uLlJlc3BvbnNlIC1hbmQgW2ludF0kXy5FeGNlcHRpb24uUmVzcG9uc2UuU3RhdHVzQ29kZSAtZXEgNDAxKSB7CiAgICAgICAgICAgICAgICAgICAgJF8uRXhjZXB0aW9uLlJlc3BvbnNlLkRpc3Bvc2UoKQogICAgICAgICAgICAgICAgICAgIHJldHVybiAhJFByb2Nlc3MuSGFzRXhpdGVkCiAgICAgICAgICAgICAgICB9CiAgICAgICAgICAgICAgICB0aHJvdwogICAgICAgICAgICB9CiAgICAgICAgfSBjYXRjaCB7IH0KICAgICAgICBTdGFydC1TbGVlcCAtTWlsbGlzZWNvbmRzIDUwMAogICAgfQogICAgJGZhbHNlCn0KCmZ1bmN0aW9uIFJlYWQtR3JlZXRpbmdIZWFsdGgoJEFkZHJlc3MpIHsKICAgICRyZXF1ZXN0ID0gW05ldC5IdHRwV2ViUmVxdWVzdF06OkNyZWF0ZSgkQWRkcmVzcykKICAgICRyZXF1ZXN0LlRpbWVvdXQgPSAyMDAwCiAgICAkcmVxdWVzdC5SZWFkV3JpdGVUaW1lb3V0ID0gMjAwMAogICAgJHJlcXVlc3QuUHJveHkgPSAkbnVsbAogICAgJHJlc3BvbnNlID0gJHJlcXVlc3QuR2V0UmVzcG9uc2UoKQogICAgdHJ5IHsKICAgICAgICAkcmVhZGVyID0gTmV3LU9iamVjdCBJTy5TdHJlYW1SZWFkZXIoJHJlc3BvbnNlLkdldFJlc3BvbnNlU3RyZWFtKCkpCiAgICAgICAgdHJ5IHsgJHJlYWRlci5SZWFkVG9FbmQoKSB9IGZpbmFsbHkgeyAkcmVhZGVyLkRpc3Bvc2UoKSB9CiAgICB9IGZpbmFsbHkgeyAkcmVzcG9uc2UuRGlzcG9zZSgpIH0KfQoKZnVuY3Rpb24gU3RvcC1HcmVldGluZ1Byb2Nlc3MoJFByb2Nlc3MpIHsKICAgIGlmICgkUHJvY2VzcyAtYW5kICEkUHJvY2Vzcy5IYXNFeGl0ZWQpIHsKICAgICAgICAkUHJvY2Vzcy5LaWxsKCkKICAgICAgICBpZiAoISRQcm9jZXNzLldhaXRGb3JFeGl0KDEwMDAwKSkgeyB0aHJvdyAnUHJldmlvdXMgR3JlZXRpbmcgV2ViIHByb2Nlc3MgZGlkIG5vdCBleGl0LicgfQogICAgfQp9CgpmdW5jdGlvbiBCYWNrdXAtR3JlZXRpbmdEYXRhYmFzZSgkQ29uZmlnLCAkV29yaywgJElkKSB7CiAgICAkYmFja3VwID0gSm9pbi1QYXRoICRXb3JrICJiYWNrdXAtJElkIgogICAgTmV3LUl0ZW0gLUl0ZW1UeXBlIERpcmVjdG9yeSAtUGF0aCAkYmFja3VwIC1Gb3JjZSB8IE91dC1OdWxsCiAgICBmb3JlYWNoICgkc3VmZml4IGluIEAoJycsICctd2FsJywgJy1zaG0nLCAnLWpvdXJuYWwnKSkgewogICAgICAgICRmaWxlID0gJENvbmZpZy5EYXRhYmFzZSArICRzdWZmaXgKICAgICAgICBpZiAoVGVzdC1QYXRoIC1MaXRlcmFsUGF0aCAkZmlsZSkgeyBDb3B5LUl0ZW0gLUxpdGVyYWxQYXRoICRmaWxlIC1EZXN0aW5hdGlvbiAkYmFja3VwIC1Gb3JjZSB9CiAgICB9Cn0KCmlmICgkRnVuY3Rpb25zT25seSkgeyByZXR1cm4gfQoKJGNvbmZpZyA9IEdldC1Db250ZW50IC1MaXRlcmFsUGF0aCAoSm9pbi1QYXRoICRQU1NjcmlwdFJvb3QgJ2NvbmZpZy5qc29uJykgLVJhdyB8IENvbnZlcnRGcm9tLUpzb24KJHdvcmsgPSBKb2luLVBhdGggJFBTU2NyaXB0Um9vdCAnd29yaycKJHN0YXRlRmlsZSA9IEpvaW4tUGF0aCAkd29yayAnc3RhdHVzLmpzb24nCiRzdGF0ZSA9IEdldC1Db250ZW50IC1MaXRlcmFsUGF0aCAkc3RhdGVGaWxlIC1SYXcgfCBDb252ZXJ0RnJvbS1Kc29uCmlmICgkc3RhdGUuYWN0aXZlIC1ub3RtYXRjaCAnXlxkezE3fSQnIC1vciAkc3RhdGUuYXR0ZW1wdGVkIC1ub3RtYXRjaCAnXlxkezE3fSQnKSB7IHRocm93ICdJbnZhbGlkIGRlcGxveW1lbnQgc3RhdGUuJyB9CgpmdW5jdGlvbiBXcml0ZS1TdGF0dXMoJFBoYXNlLCAkRGV0YWlsID0gJycpIHsKICAgICRzdGF0ZS5waGFzZSA9ICRQaGFzZQogICAgJHN0YXRlLmRldGFpbCA9ICREZXRhaWwKICAgICRzdGF0ZS5jaGVja2VkID0gW0RhdGVUaW1lXTo6VXRjTm93LlRvU3RyaW5nKCdvJykKICAgICRqc29uID0gJHN0YXRlIHwgQ29udmVydFRvLUpzb24gLUNvbXByZXNzCiAgICAkdGVtcCA9ICIkc3RhdGVGaWxlLnRtcCIKICAgIFtJTy5GaWxlXTo6V3JpdGVBbGxUZXh0KCR0ZW1wLCAkanNvbiwgW1RleHQuRW5jb2RpbmddOjpVVEY4KQogICAgZm9yICgkYXR0ZW1wdCA9IDA7ICRhdHRlbXB0IC1sdCAzOyAkYXR0ZW1wdCsrKSB7CiAgICAgICAgdHJ5IHsKICAgICAgICAgICAgW0lPLkZpbGVdOjpSZXBsYWNlKCR0ZW1wLCAkc3RhdGVGaWxlLCAiJHN0YXRlRmlsZS5iYWsiKQogICAgICAgICAgICByZXR1cm4KICAgICAgICB9IGNhdGNoIFtJTy5JT0V4Y2VwdGlvbl0gewogICAgICAgICAgICBpZiAoJGF0dGVtcHQgLWVxIDIpIHsgdGhyb3cgfQogICAgICAgICAgICBTdGFydC1TbGVlcCAtTWlsbGlzZWNvbmRzIDEwMAogICAgICAgIH0KICAgIH0KfQoKJHNlcnZlciA9ICRudWxsCiRpZ25vcmVkID0gTmV3LU9iamVjdCAnU3lzdGVtLkNvbGxlY3Rpb25zLkdlbmVyaWMuSGFzaFNldFtzdHJpbmddJwp0cnkgewogICAgd2hpbGUgKCR0cnVlKSB7CiAgICAgICAgaWYgKCEkc2VydmVyIC1vciAkc2VydmVyLkhhc0V4aXRlZCkgewogICAgICAgICAgICAkc2VydmVyID0gU3RhcnQtR3JlZXRpbmdQcm9jZXNzICRjb25maWcgKEpvaW4tUGF0aCAkd29yayAkc3RhdGUuYWN0aXZlKQogICAgICAgICAgICBpZiAoIShXYWl0LUdyZWV0aW5nSGVhbHRoeSAkY29uZmlnICRzZXJ2ZXIpKSB7CiAgICAgICAgICAgICAgICBTdG9wLUdyZWV0aW5nUHJvY2VzcyAkc2VydmVyCiAgICAgICAgICAgICAgICBXcml0ZS1TdGF0dXMgJ3VuYXZhaWxhYmxlJyAnVGhlIGFjdGl2ZSB2ZXJzaW9uIGZhaWxlZCBpdHMgbG9jYWwgaGVhbHRoIGNoZWNrLicKICAgICAgICAgICAgICAgIFN0YXJ0LVNsZWVwIC1TZWNvbmRzIDMwCiAgICAgICAgICAgICAgICBjb250aW51ZQogICAgICAgICAgICB9CiAgICAgICAgICAgIFdyaXRlLVN0YXR1cyAnb25saW5lJwogICAgICAgIH0KICAgICAgICAkcGVuZGluZyA9IEAoR2V0LUNoaWxkSXRlbSAtTGl0ZXJhbFBhdGggJGNvbmZpZy5JbmJveCAtRmlsdGVyICcqLnNpZycgLUZpbGUgLUVycm9yQWN0aW9uIFNpbGVudGx5Q29udGludWUgfAogICAgICAgICAgICBXaGVyZS1PYmplY3QgeyAkXy5CYXNlTmFtZSAtbWF0Y2ggJ15cZHsxN30kJyAtYW5kICRfLkJhc2VOYW1lIC1ndCAkc3RhdGUuYXR0ZW1wdGVkIC1hbmQgISRpZ25vcmVkLkNvbnRhaW5zKCRfLkJhc2VOYW1lKSB9IHwKICAgICAgICAgICAgU29ydC1PYmplY3QgQmFzZU5hbWUgLURlc2NlbmRpbmcgfCBTZWxlY3QtT2JqZWN0IC1GaXJzdCAxKQogICAgICAgIGlmICgkcGVuZGluZy5Db3VudCkgewogICAgICAgICAgICAkaWQgPSAkcGVuZGluZ1swXS5CYXNlTmFtZQogICAgICAgICAgICAkY2FuZGlkYXRlID0gJG51bGwKICAgICAgICAgICAgdHJ5IHsKICAgICAgICAgICAgICAgICRkaXJlY3RvcnkgPSBSZWFkLUdyZWV0aW5nUGFja2FnZSAkY29uZmlnLkluYm94ICR3b3JrICRpZCAkY29uZmlnLlB1YmxpY0tleQogICAgICAgICAgICAgICAgJHN0YXRlLmF0dGVtcHRlZCA9ICRpZAogICAgICAgICAgICAgICAgU3RvcC1HcmVldGluZ1Byb2Nlc3MgJHNlcnZlcgogICAgICAgICAgICAgICAgQmFja3VwLUdyZWV0aW5nRGF0YWJhc2UgJGNvbmZpZyAkd29yayAkaWQKICAgICAgICAgICAgICAgICRjYW5kaWRhdGUgPSBTdGFydC1HcmVldGluZ1Byb2Nlc3MgJGNvbmZpZyAkZGlyZWN0b3J5CiAgICAgICAgICAgICAgICBpZiAoIShXYWl0LUdyZWV0aW5nSGVhbHRoeSAkY29uZmlnICRjYW5kaWRhdGUpKSB7IHRocm93ICdUaGUgbmV3IHZlcnNpb24gZmFpbGVkIGl0cyBsb2NhbCBoZWFsdGggY2hlY2suJyB9CiAgICAgICAgICAgICAgICAkc2VydmVyID0gJGNhbmRpZGF0ZQogICAgICAgICAgICAgICAgJHN0YXRlLmFjdGl2ZSA9ICRpZAogICAgICAgICAgICAgICAgV3JpdGUtU3RhdHVzICdvbmxpbmUnCiAgICAgICAgICAgIH0gY2F0Y2ggewogICAgICAgICAgICAgICAgJG51bGwgPSAkaWdub3JlZC5BZGQoJGlkKQogICAgICAgICAgICAgICAgU3RvcC1HcmVldGluZ1Byb2Nlc3MgJGNhbmRpZGF0ZQogICAgICAgICAgICAgICAgV3JpdGUtU3RhdHVzICdyZWplY3RlZCcgJF8uRXhjZXB0aW9uLk1lc3NhZ2UKICAgICAgICAgICAgICAgIGlmICgkc2VydmVyLkhhc0V4aXRlZCkgewogICAgICAgICAgICAgICAgICAgICRzZXJ2ZXIgPSBTdGFydC1HcmVldGluZ1Byb2Nlc3MgJGNvbmZpZyAoSm9pbi1QYXRoICR3b3JrICRzdGF0ZS5hY3RpdmUpCiAgICAgICAgICAgICAgICAgICAgaWYgKCEoV2FpdC1HcmVldGluZ0hlYWx0aHkgJGNvbmZpZyAkc2VydmVyKSkgewogICAgICAgICAgICAgICAgICAgICAgICBTdG9wLUdyZWV0aW5nUHJvY2VzcyAkc2VydmVyCiAgICAgICAgICAgICAgICAgICAgICAgIFdyaXRlLVN0YXR1cyAndW5hdmFpbGFibGUnICdUaGUgcHJldmlvdXMgdmVyc2lvbiBmYWlsZWQgdG8gcmVzdGFydC4nCiAgICAgICAgICAgICAgICAgICAgfQogICAgICAgICAgICAgICAgfQogICAgICAgICAgICB9CiAgICAgICAgfQogICAgICAgIFN0YXJ0LVNsZWVwIC1TZWNvbmRzIDEwCiAgICB9Cn0gZmluYWxseSB7IFN0b3AtR3JlZXRpbmdQcm9jZXNzICRzZXJ2ZXIgfQo='

if ($PSScriptRoot.StartsWith('\\') -or !(Get-NetIPAddress -AddressFamily IPv4 | Where-Object IPAddress -eq $targetIp)) {
    throw "Run the installer on server $targetIp from its local project folder."
}
if ($release -notmatch '^\d{17}$') { throw 'Prepare the installer using Publish-GreetingRemoteUpdate.ps1.' }
$taskName = 'LeHoangRobotics Greeting Web'
$root = Join-Path $env:ProgramData 'LeHoangRobotics\GreetingWeb'
$db = Join-Path $PSScriptRoot 'bin\Debug\net8.0\cloud_fleet.db'
$inbox = Join-Path $PSScriptRoot 'remote-updates'
$dotnet = (Get-Command dotnet.exe -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
$keyFile = Join-Path $env:LOCALAPPDATA 'LeHoangRobotics\Greetingbot\admin-key.dpapi'
if (!(Test-Path -LiteralPath $db -PathType Leaf)) { throw "Existing database not found at $db." }
$existingTask = Get-ScheduledTask -TaskName $taskName -ErrorAction SilentlyContinue
if ($existingTask) {
    if ($existingTask.State -in @('Running','Ready')) {
        Write-Host 'Remote updater is already installed.'
        return
    }
    throw "Check disabled scheduled task '$taskName' before running the installer again."
}
$settings = @{}
foreach ($name in @('GREETING_ADMIN_KEY','GREETING_SPEECH_TOKEN','GREETING_ANSWER_MODEL','GREETING_TIME_ZONE',
        'GREETING_ROBOT_ADB_SERIAL','GREETING_ADB_PATH','OPENAI_API_KEY','OPENAI_API_KEY_FILE')) {
    $value = [Environment]::GetEnvironmentVariable($name)
    if ($value) { $settings[$name] = $value }
}
if (!$settings.GREETING_ADMIN_KEY -and (Test-Path -LiteralPath $keyFile -PathType Leaf)) {
    $secret = (Get-Content -LiteralPath $keyFile -Raw).Trim() | ConvertTo-SecureString
    try { $settings.GREETING_ADMIN_KEY = [Net.NetworkCredential]::new('', $secret).Password }
    finally { $secret.Dispose() }
}
if (!$settings.GREETING_ADMIN_KEY -or $settings.GREETING_ADMIN_KEY.Length -lt 24) {
    throw 'Run with the same Windows account that started Greeting Web before, so its existing admin key can be read.'
}
if ($settings.OPENAI_API_KEY_FILE) {
    $settings.OPENAI_API_KEY = [IO.File]::ReadAllText($settings.OPENAI_API_KEY_FILE)
    $settings.Remove('OPENAI_API_KEY_FILE')
}
$settings.GREETING_LAN_AUTO_PAIRING = 'true'

# Locate and remember the existing runtime. Do not stop a different service on this port.
$ids = @(Get-NetTCPConnection -LocalPort 5050 -State Listen -ErrorAction SilentlyContinue |
    Select-Object -ExpandProperty OwningProcess -Unique)
if ($ids.Count -ne 1) { throw 'Start the existing Greeting Web before the one-time migration.' }
$previous = Get-CimInstance Win32_Process -Filter "ProcessId=$($ids[0])"
$previousDll = [regex]::Match($previous.CommandLine, '(?:"(?<path>[^"]*\\LeHoangCloudServer\.dll)"|(?<path>[A-Za-z]:\\[^"\r\n]*?\\LeHoangCloudServer\.dll)(?:\s|$))').Groups['path'].Value
if (!$previousDll -and $previous.ExecutablePath -like '*\LeHoangCloudServer.exe') {
    $previousDll = [IO.Path]::ChangeExtension($previous.ExecutablePath, '.dll')
}
if (!$previousDll -or !(Test-Path -LiteralPath $previousDll -PathType Leaf) -or
        (Get-CimInstance Win32_Service -Filter "ProcessId=$($ids[0])" | Select-Object -First 1)) {
    throw 'Port 5050 is not owned by the expected console installation.'
}

function Add-GreetingPermission($Path, $Sid, $Rights, $Inheritance) {
    $acl = Get-Acl -LiteralPath $Path
    $identity = [Security.Principal.SecurityIdentifier]::new($Sid)
    $rule = [Security.AccessControl.FileSystemAccessRule]::new($identity, $Rights, $Inheritance, 'None', 'Allow')
    $acl.SetAccessRule($rule)
    Set-Acl -LiteralPath $Path -AclObject $acl
}

New-Item -ItemType Directory -Path $root -Force | Out-Null
$acl = Get-Acl -LiteralPath $root
$acl.SetAccessRuleProtection($true, $false)
foreach ($existingRule in @($acl.Access)) { $null = $acl.RemoveAccessRuleSpecific($existingRule) }
$inherit = [Security.AccessControl.InheritanceFlags]'ContainerInherit,ObjectInherit'
foreach ($sid in @('S-1-5-18','S-1-5-32-544')) {
    $identity = [Security.Principal.SecurityIdentifier]::new($sid)
    $acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new($identity,'FullControl',$inherit,'None','Allow'))
}
Set-Acl -LiteralPath $root -AclObject $acl
$service = 'S-1-5-19'
Add-GreetingPermission $root $service 'ReadAndExecute' $inherit
$work = Join-Path $root 'work'
New-Item -ItemType Directory -Path $work -Force | Out-Null
Add-GreetingPermission $work $service 'Modify' $inherit
Add-GreetingPermission $inbox $service 'ReadAndExecute' $inherit
Add-GreetingPermission (Split-Path -Parent $db) $service 'Modify' $inherit

$workerPath = Join-Path $root 'Run-GreetingRemoteUpdater.ps1'
[IO.File]::WriteAllBytes($workerPath, [Convert]::FromBase64String($worker))
. $workerPath -FunctionsOnly
$initial = Join-Path $work $release
if (!(Test-Path -LiteralPath $initial)) { $null = Read-GreetingPackage $inbox $work $release $publicKey }
if ((Get-Content -LiteralPath (Join-Path $initial 'wwwroot\deployment-id.txt') -Raw).Trim() -ne $release) {
    throw 'Initial release is incomplete.'
}
$data = [Text.Encoding]::UTF8.GetBytes(($settings | ConvertTo-Json -Compress))
$encrypted = [Security.Cryptography.ProtectedData]::Protect($data, $null, 'LocalMachine')
$config = [pscustomobject]@{ Inbox=$inbox; Dotnet=$dotnet; Database=$db; Port=5050; PublicKey=$publicKey; Secrets=[Convert]::ToBase64String($encrypted) }
$config | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $root 'config.json') -Encoding UTF8
@{ active=$release; attempted=$release; phase='starting'; detail=''; checked='' } | ConvertTo-Json |
    Set-Content -LiteralPath (Join-Path $work 'status.json') -Encoding UTF8

$powerShell = Join-Path $PSHOME 'powershell.exe'
$action = New-ScheduledTaskAction -Execute $powerShell -Argument ('-NoProfile -NonInteractive -ExecutionPolicy Bypass -File "' + $workerPath + '"')
$trigger = New-ScheduledTaskTrigger -AtStartup
$principal = New-ScheduledTaskPrincipal -UserId $service -LogonType ServiceAccount -RunLevel Limited
$policy = New-ScheduledTaskSettingsSet -ExecutionTimeLimit ([TimeSpan]::Zero) -MultipleInstances IgnoreNew `
    -RestartCount 3 -RestartInterval (New-TimeSpan -Minutes 1) -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable

$cutover = $false
try {
    $null = Register-ScheduledTask -TaskName $taskName -Action $action -Trigger $trigger -Principal $principal -Settings $policy
    $oldProcess = Get-Process -Id $ids[0]
    $cutover = $true
    Stop-GreetingProcess $oldProcess
    Backup-GreetingDatabase $config $work "initial-$release"
    Start-ScheduledTask -TaskName $taskName
    $deadline = [DateTime]::UtcNow.AddSeconds(45)
    while ([DateTime]::UtcNow -lt $deadline) {
        try { $state = Get-Content -LiteralPath (Join-Path $work 'status.json') -Raw -ErrorAction Stop | ConvertFrom-Json }
        catch [IO.IOException] { Start-Sleep -Milliseconds 150; continue }
        if ($state.phase -eq 'online') {
            Write-Host "Ready. Web: http://${targetIp}:5050/greeting-platform.html"
            Write-Host 'The server will start automatically. You can close this window.'
            return
        }
        if ($state.phase -eq 'unavailable') { break }
        Start-Sleep -Seconds 1
    }
    throw 'The updater did not pass its health check.'
} catch {
    if (Get-ScheduledTask -TaskName $taskName -ErrorAction SilentlyContinue) {
        Stop-ScheduledTask -TaskName $taskName -ErrorAction SilentlyContinue
        Unregister-ScheduledTask -TaskName $taskName -Confirm:$false
    }
    if ($cutover -and $oldProcess.HasExited) {
        $null = Start-GreetingProcess $config (Split-Path -Parent $previousDll)
        Write-Warning 'Attempted to restart the previous Greeting Web version.'
    }
    throw
}

