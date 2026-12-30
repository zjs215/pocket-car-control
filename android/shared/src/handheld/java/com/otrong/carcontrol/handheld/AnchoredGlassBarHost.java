package com.otrong.carcontrol.handheld;

import android.content.Context;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

/**
 * Content-anchored frosted-glass bar container whose height is determined exclusively by its
 * foreground {@code anchorContentView} (never inflating backdrop/tint overlay layers to full screen).
 */
public final class AnchoredGlassBarHost extends FrameLayout {
    private View anchorContentView;

    public AnchoredGlassBarHost(Context context) {
        super(context);
        setClipChildren(true);
        setClipToPadding(true);
        setOutlineProvider(ViewOutlineProvider.BOUNDS);
        setClipToOutline(true);
    }

    public void setAnchorContentView(View anchorContentView) {
        this.anchorContentView = anchorContentView;
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        View anchor = anchorContentView;
        if (anchor == null || anchor.getParent() != this || anchor.getVisibility() == GONE) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }
        measureChildWithMargins(anchor, widthMeasureSpec, 0, heightMeasureSpec, 0);
        LayoutParams anchorLp = (LayoutParams) anchor.getLayoutParams();
        int contentW = Math.max(0, anchor.getMeasuredWidth() + anchorLp.leftMargin + anchorLp.rightMargin
                + getPaddingLeft() + getPaddingRight());
        int contentH = Math.max(0, anchor.getMeasuredHeight() + anchorLp.topMargin + anchorLp.bottomMargin
                + getPaddingTop() + getPaddingBottom());

        int resolvedW = resolveSize(contentW, widthMeasureSpec);
        int resolvedH = resolveSize(contentH, heightMeasureSpec);
        int exactW = Math.max(0, resolvedW - getPaddingLeft() - getPaddingRight());
        int exactH = Math.max(0, resolvedH - getPaddingTop() - getPaddingBottom());
        int childWSpec = MeasureSpec.makeMeasureSpec(exactW, MeasureSpec.EXACTLY);
        int childHSpec = MeasureSpec.makeMeasureSpec(exactH, MeasureSpec.EXACTLY);

        for (int i = 0, count = getChildCount(); i < count; i++) {
            View child = getChildAt(i);
            if (child == anchor || child.getVisibility() == GONE) continue;
            child.measure(childWSpec, childHSpec);
        }
        setMeasuredDimension(resolvedW, resolvedH);
    }
}
