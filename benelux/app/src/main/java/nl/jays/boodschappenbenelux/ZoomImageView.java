package nl.jays.boodschappenbenelux;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.ImageView;

/** A bounded in-app image viewer for long receipts: pinch to zoom and drag to read. */
final class ZoomImageView extends ImageView {
  private final Matrix transform = new Matrix();
  private final ScaleGestureDetector detector;
  private float scale = 1, base = 1, lastX, lastY;

  ZoomImageView(Context context) {
    super(context);
    setScaleType(ScaleType.MATRIX);
    detector =
        new ScaleGestureDetector(
            context,
            new ScaleGestureDetector.SimpleOnScaleGestureListener() {
              @Override
              public boolean onScale(ScaleGestureDetector d) {
                float next = Math.max(base, Math.min(base * 12, scale * d.getScaleFactor()));
                transform.postScale(next / scale, next / scale, d.getFocusX(), d.getFocusY());
                scale = next;
                bound();
                return true;
              }
            });
    setContentDescription("Bonafbeelding. Knijp om te zoomen en sleep om te lezen.");
  }

  @Override
  public void setImageBitmap(Bitmap bitmap) {
    super.setImageBitmap(bitmap);
    fit();
  }

  @Override
  protected void onSizeChanged(int w, int h, int oldW, int oldH) {
    super.onSizeChanged(w, h, oldW, oldH);
    fit();
  }

  private void fit() {
    if (getDrawable() == null || getWidth() == 0 || getHeight() == 0) return;
    base =
        Math.min(
            (float) getWidth() / getDrawable().getIntrinsicWidth(),
            (float) getHeight() / getDrawable().getIntrinsicHeight());
    scale = base;
    transform.setScale(base, base);
    bound();
  }

  private void bound() {
    if (getDrawable() == null) return;
    android.graphics.RectF rect =
        new android.graphics.RectF(
            0, 0, getDrawable().getIntrinsicWidth(), getDrawable().getIntrinsicHeight());
    transform.mapRect(rect);
    float dx =
        rect.width() < getWidth()
            ? (getWidth() - rect.width()) / 2 - rect.left
            : rect.left > 0 ? -rect.left : rect.right < getWidth() ? getWidth() - rect.right : 0;
    float dy =
        rect.height() < getHeight()
            ? (getHeight() - rect.height()) / 2 - rect.top
            : rect.top > 0 ? -rect.top : rect.bottom < getHeight() ? getHeight() - rect.bottom : 0;
    transform.postTranslate(dx, dy);
    setImageMatrix(transform);
  }

  @Override
  public boolean onTouchEvent(MotionEvent event) {
    getParent().requestDisallowInterceptTouchEvent(true);
    detector.onTouchEvent(event);
    if (event.getActionMasked() == MotionEvent.ACTION_MOVE
        && !detector.isInProgress()
        && event.getPointerCount() == 1) {
      transform.postTranslate(event.getX() - lastX, event.getY() - lastY);
      bound();
    }
    lastX = event.getX();
    lastY = event.getY();
    if (event.getActionMasked() == MotionEvent.ACTION_UP) {
      performClick();
      getParent().requestDisallowInterceptTouchEvent(false);
    }
    return true;
  }

  @Override
  public boolean performClick() {
    super.performClick();
    return true;
  }
}
