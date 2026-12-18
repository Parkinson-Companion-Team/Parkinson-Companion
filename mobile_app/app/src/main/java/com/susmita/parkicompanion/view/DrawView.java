package com.susmita.parkicompanion.view;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

public class DrawView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final List<Path> paths = new ArrayList<>();
    private Path currentPath;
    private Bitmap importedImage;

    public DrawView(Context context, AttributeSet attrs) {
        super(context, attrs);
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(8f * getResources().getDisplayMetrics().density);
        setBackgroundColor(Color.WHITE);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = MeasureSpec.getSize(heightMeasureSpec);
        int size = Math.min(width, height > 0 ? height : width);
        setMeasuredDimension(size, size);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        drawImportedImage(canvas, getWidth(), getHeight());
        for (Path path : paths) {
            canvas.drawPath(path, paint);
        }
        if (currentPath != null) {
            canvas.drawPath(currentPath, paint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                currentPath = new Path();
                currentPath.moveTo(event.getX(), event.getY());
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (currentPath != null) {
                    currentPath.lineTo(event.getX(), event.getY());
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (currentPath != null) {
                    currentPath.lineTo(event.getX(), event.getY());
                    paths.add(currentPath);
                    currentPath = null;
                    invalidate();
                }
                return true;
            default:
                return true;
        }
    }

    public void clear() {
        paths.clear();
        currentPath = null;
        if (importedImage != null) {
            importedImage.recycle();
            importedImage = null;
        }
        invalidate();
    }

    public void setImportedImage(Bitmap image) {
        if (importedImage != null && importedImage != image) {
            importedImage.recycle();
        }
        importedImage = image;
        invalidate();
    }

    public boolean isEmpty() {
        return importedImage == null && paths.isEmpty() && currentPath == null;
    }

    public Bitmap export() {
        Bitmap bitmap = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        float width = getWidth() == 0 ? 1024f : getWidth();
        float height = getHeight() == 0 ? 1024f : getHeight();
        canvas.scale(1024f / width, 1024f / height);
        drawImportedImage(canvas, width, height);
        for (Path path : paths) {
            canvas.drawPath(path, paint);
        }
        if (currentPath != null) {
            canvas.drawPath(currentPath, paint);
        }
        return bitmap;
    }

    private void drawImportedImage(Canvas canvas, float width, float height) {
        if (importedImage == null || width <= 0 || height <= 0) {
            return;
        }

        float scale = Math.min(width / importedImage.getWidth(), height / importedImage.getHeight());
        float imageWidth = importedImage.getWidth() * scale;
        float imageHeight = importedImage.getHeight() * scale;
        float left = (width - imageWidth) / 2f;
        float top = (height - imageHeight) / 2f;
        canvas.drawBitmap(importedImage, null,
                new RectF(left, top, left + imageWidth, top + imageHeight), imagePaint);
    }
}
