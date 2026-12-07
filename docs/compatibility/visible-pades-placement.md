# Local visible PAdES subset

Invariants: the one approved page and rectangle must match the requested rotated
MediaBox coordinate frame, fit inside both effective page boxes, and not
intersect any existing signature widget on that page. Page rotations 0/90/180/270
are inverse-mapped into default user space; the fixed stamp counter-rotates.
Nonnegative MediaBox/CropBox origins are supported; negative origins and
non-unit UserUnit fail closed. No silent clipping, page fallback, layer text,
custom appearance, page ranges or visible batch. Unlike AutoFirma's
PdfUtil.correctPositionSignature, this subset rejects overflows rather than
altering the request.

The fixed opaque white stamp is bounded to 100–480 by 24–160 points, aspect
ratio 2–8, and disclosed with its page and exact rotated coordinates before
consent. It can cover ordinary page content, but not a prior signature widget.
Incremental output must preserve the byte prefix, every historical CMS,
old page annotations and old field widgets; the new visible widget must occur
exactly once on the selected page, with expected rectangle, flags, matrix,
resources and decoded appearance.
